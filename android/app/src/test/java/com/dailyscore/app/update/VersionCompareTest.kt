// app/src/test/java/com/dailyscore/app/update/VersionCompareTest.kt
// W5：版本比较纯函数 isNewer() 的 JVM 单元测试（不依赖 Android / 网络）。
package com.dailyscore.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {

    /** 逐段按数字比较："0.10.0" 比 "0.9.1" 新（不是字符串比较）。 */
    @Test
    fun doubleDigitSegmentComparesNumeric() {
        assertTrue(isNewer("0.10.0", "0.9.1"))
    }

    /** 相同版本不算新版本。 */
    @Test
    fun equalVersionsAreNotNewer() {
        assertFalse(isNewer("0.2.0", "0.2.0"))
    }

    /** 前缀 v 要忽略。 */
    @Test
    fun vPrefixIsIgnored() {
        assertTrue(isNewer("v0.3.0", "0.2.0"))
        assertFalse(isNewer("v0.2.0", "0.2.0"))
        assertTrue(isNewer("V0.3.0", "0.2.0"))
    }

    /** 缺失的段按 0："0.2.0" 与 "0.2" 相等。 */
    @Test
    fun missingSegmentsCountAsZero() {
        assertFalse(isNewer("0.2.0", "0.2"))
        assertFalse(isNewer("0.2", "0.2.0"))
        assertTrue(isNewer("0.2.1", "0.2"))
        assertTrue(isNewer("0.3", "0.2.9"))
    }

    /** -beta 之类的后缀只影响显示，比较时忽略；1.0.0-beta 比 0.9.9 新。 */
    @Test
    fun prereleaseSuffixIsIgnored() {
        assertTrue(isNewer("1.0.0-beta", "0.9.9"))
        assertFalse(isNewer("1.0.0-beta", "1.0.0"))
    }

    /** 需求里的例子：v0.3.0 比 0.2.0 新。 */
    @Test
    fun v030IsNewerThanV020() {
        assertTrue(isNewer("v0.3.0", "0.2.0"))
    }

    /** 位数更多的段也要按数字比，不能按字符串比。 */
    @Test
    fun segmentTenIsGreaterThanSegmentNine() {
        assertTrue(isNewer("0.1.10", "0.1.9"))
        assertFalse(isNewer("0.1.9", "0.1.10"))
    }

    /** 空的 / 乱写的版本号按 0 处理，不崩溃。 */
    @Test
    fun invalidVersionsDoNotCrash() {
        assertFalse(isNewer("", ""))
        assertFalse(isNewer("abc", "abc"))
    }
}
