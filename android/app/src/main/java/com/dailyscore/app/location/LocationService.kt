// app/src/main/java/com/dailyscore/app/location/LocationService.kt
// 与 iOS 版 DailyScore/Services/LocationService.swift 一一对应：
// 打卡时取一次定位（10 秒超时），并判断是否在计划地点。只申请「使用 App 期间」权限，坐标只存本机。
// 不依赖 Google Play Services，只用系统 android.location.LocationManager。
package com.dailyscore.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.LocationChecker
import com.dailyscore.app.data.SavedPlaceEntity
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.PlaceKind
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * 定位 + 地点判定。对应 iOS LocationService：
 * - [currentLocation]：取一次当前位置，超时/无权限/失败返回 null；
 * - [match]：与 iOS match(_:planned:places:) 完全一致的判定规则；
 * - [checker]：桥接到 DayRepository 的 [LocationChecker] 接口（打卡时自动定位判定）。
 */
object LocationService {

    /** 定位精度上限：超过 200m 的定位不用于判定（iOS: horizontalAccuracy < 200）。 */
    private const val MAX_ACCURACY_METERS = 200f

    /** 判定时把定位误差算进去的宽松上限（iOS: min(max(accuracy, 0), 100)）。 */
    private const val MAX_ACCURACY_SLACK_METERS = 100.0

    /** 先 GPS，再不济用网络定位。 */
    private val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)

    @Volatile
    private var appContext: Context? = null

    /**
     * 在 Application/MainActivity 启动时调用一次，绑定 App context；
     * 之后 [checker] 才能在打卡时访问系统定位。重复调用无副作用。
     */
    fun install(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * DayRepository 构造用（对应 iOS `checkPlace(planned:places:)`）。
     * 需先调用 [install]；未安装时不会访问系统定位：地点为 any 返回 notRequired，其余返回 unknown。
     */
    val checker: LocationChecker = LocationChecker { place ->
        val context = appContext
        if (context == null) {
            match(location = null, planned = place, places = emptyList())
        } else {
            check(context, place)
        }
    }

    /** 显式绑定 Context 的工厂（不依赖 [install]，推荐直接用它构造 DayRepository）。 */
    fun createChecker(context: Context): LocationChecker {
        val app = context.applicationContext
        return LocationChecker { place -> check(app, place) }
    }

    // MARK: 取一次定位

    /**
     * 取一次当前位置；无权限、超时、或精度不够时返回 null（超时后用 getLastKnownLocation 兜底）。
     * 只申请「使用 App 期间」定位权限，不请求任何后台定位。
     */
    suspend fun currentLocation(context: Context, timeoutMs: Long = 10_000L): Location? {
        if (!hasLocationPermission(context)) return null
        val app = context.applicationContext
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        val live = withTimeoutOrNull(timeoutMs) { awaitSingleUpdate(manager) }
        if (live != null) return live

        // 超时兜底：用系统缓存的最后位置（同样要求精度 < 200m）。
        return runCatching { bestLastKnownLocation(manager) }.getOrNull()
    }

    /** 注册 GPS/NETWORK 单次更新，拿到第一个精度合格的定位后立刻取消监听。 */
    private suspend fun awaitSingleUpdate(manager: LocationManager): Location? =
        suspendCancellableCoroutine { continuation ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (!continuation.isActive || !isUsable(location)) return
                    runCatching { manager.removeUpdates(this) }
                    continuation.resume(location)
                }

                // API 30+ 这些方法都有默认实现，这里保留空实现以兼容旧系统回调。
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }

            // 先登记取消回调，避免在注册监听的间隙被超时取消而漏掉 removeUpdates。
            continuation.invokeOnCancellation {
                runCatching { manager.removeUpdates(listener) }
            }

            var requested = 0
            try {
                for (provider in PROVIDERS) {
                    if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) {
                        continue
                    }
                    val ok = runCatching {
                        manager.requestLocationUpdates(
                            provider,
                            0L,
                            0f,
                            listener,
                            Looper.getMainLooper(),
                        )
                        true
                    }.getOrDefault(false)
                    if (ok) requested++
                }
            } catch (_: SecurityException) {
                continuation.resume(null)
                return@suspendCancellableCoroutine
            }

            if (requested == 0) {
                continuation.resume(null)
                return@suspendCancellableCoroutine
            }
        }

    private fun bestLastKnownLocation(manager: LocationManager): Location? {
        var best: Location? = null
        for (provider in PROVIDERS) {
            val location = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                ?: continue
            if (!isUsable(location)) continue
            if (best == null || location.accuracy < best.accuracy) best = location
        }
        return best
    }

    // MARK: 判定（与 iOS LocationService.match 完全一致）

    /**
     * 地点判定，规则逐条对应 iOS：
     * 1. 计划地点为 any → notRequired（不需要定位）；
     * 2. 没有定位 → unknown；
     * 3. 没有对应计划地点（用户没保存学校/家坐标）→ unknown；
     * 4. distance <= radius + min(max(accuracy, 0), 100) → inPlace，否则 outside。
     */
    fun match(
        location: Location?,
        planned: PlaceKind,
        places: List<SavedPlaceEntity>,
    ): LocationMatch {
        if (!planned.needsCheck) return LocationMatch.NotRequired
        val place = places.firstOrNull { PlaceKind.of(it.kindRaw) == planned }
            ?: return if (planned == PlaceKind.School || planned == PlaceKind.Home) {
                LocationMatch.Unknown
            } else {
                LocationMatch.NotRequired
            }
        if (location == null) return LocationMatch.Unknown

        // 把定位误差算进去，避免在图书馆边上被判成「不在学校」。
        val slack = min(max(location.accuracy.toDouble(), 0.0), MAX_ACCURACY_SLACK_METERS)
        val distance = distanceMeters(location, place)
        return if (distance <= place.radius + slack) LocationMatch.InPlace else LocationMatch.Outside
    }

    /** 与 iOS checkPlace(planned:places:) 对应：先取定位再判定，一步完成。 */
    suspend fun check(context: Context, planned: PlaceKind): LocationMatch {
        if (!planned.needsCheck) return LocationMatch.NotRequired
        val places = savedPlaces(context)
        if (planned != PlaceKind.School && planned != PlaceKind.Home &&
            places.none { PlaceKind.of(it.kindRaw) == planned }
        ) {
            return LocationMatch.NotRequired
        }
        return match(currentLocation(context), planned, places)
    }

    /** 已保存的地点（学校/家）；读不到时按空处理，判定会退回 unknown。 */
    suspend fun savedPlaces(context: Context): List<SavedPlaceEntity> = runCatching {
        AppDatabase.get(context.applicationContext).dayDao().places()
    }.getOrDefault(emptyList())

    // MARK: 工具

    private fun hasLocationPermission(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** iOS: horizontalAccuracy >= 0 && < 200（Android 的 accuracy 单位同样是米）。 */
    private fun isUsable(location: Location): Boolean =
        location.accuracy >= 0f && location.accuracy < MAX_ACCURACY_METERS

    private fun distanceMeters(location: Location, place: SavedPlaceEntity): Double {
        val results = FloatArray(1)
        Location.distanceBetween(
            location.latitude,
            location.longitude,
            place.latitude,
            place.longitude,
            results,
        )
        return results[0].toDouble()
    }
}
