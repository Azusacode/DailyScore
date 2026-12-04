// DailyScore/Views/PlaceEditorView.swift
import MapKit
import SwiftData
import SwiftUI

/// 地点编辑：拖动地图让准星对准地点中心，设置半径后保存。
struct PlaceEditorView: View {
    let kind: PlaceKind

    private let currentLocation: () async -> (Double, Double)?

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @Query(sort: \SavedPlace.kindRaw) private var places: [SavedPlace]

    @State private var camera: MapCameraPosition
    @State private var center: CLLocationCoordinate2D
    @State private var radius: Double
    @State private var isLocating = false
    @State private var message: String?

    init(
        kind: PlaceKind,
        currentLocation: @escaping () async -> (Double, Double)? = { nil }
    ) {
        self.kind = kind
        self.currentLocation = currentLocation
        let fallback = CLLocationCoordinate2D(latitude: 35.681236, longitude: 139.767125)
        _center = State(initialValue: fallback)
        _radius = State(initialValue: 300)
        _camera = State(
            initialValue: .region(
                MKCoordinateRegion(
                    center: fallback,
                    span: MKCoordinateSpan(latitudeDelta: 0.008, longitudeDelta: 0.008)
                )
            )
        )
    }

    var body: some View {
        VStack(spacing: 0) {
            map
            controls
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("保存") { save() }
            }
        }
        .task {
            loadExisting()
        }
    }

    // MARK: 地图

    private var map: some View {
        Map(position: $camera) {
            MapCircle(center: center, radius: radius)
                .foregroundStyle(Color.accentColor.opacity(0.16))
                .stroke(Color.accentColor, lineWidth: 2)
            Marker(title, coordinate: center)
                .tint(Color.accentColor)
        }
        .mapStyle(.standard)
        .onMapCameraChange(frequency: .continuous) { update in
            center = update.camera.centerCoordinate
        }
        .overlay {
            crosshair
        }
        .frame(height: 360)
        .accessibilityLabel("地图，准星所在位置就是地点中心")
    }

    private var crosshair: some View {
        ZStack {
            Circle()
                .strokeBorder(Color.white, lineWidth: 2)
                .frame(width: 32, height: 32)
                .shadow(radius: 2)
            Rectangle()
                .fill(Color.white)
                .frame(width: 1.5, height: 14)
                .shadow(radius: 1)
            Rectangle()
                .fill(Color.white)
                .frame(width: 14, height: 1.5)
                .shadow(radius: 1)
            Circle()
                .fill(Color.accentColor)
                .frame(width: 5, height: 5)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    // MARK: 控件

    private var controls: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Text("判定半径")
                    .font(.subheadline)
                Slider(value: $radius, in: 100...1000, step: 50)
                Text("\(Int(radius)) 米")
                    .font(.subheadline.monospacedDigit())
                    .frame(width: 64, alignment: .trailing)
            }

            Button {
                Task { await locate() }
            } label: {
                Label(isLocating ? "定位中…" : "使用当前位置", systemImage: "location.fill")
            }
            .buttonStyle(.bordered)
            .disabled(isLocating)

            if let message {
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Text("拖动地图，把准星对准\(title)的中心；圆内算在计划地点。")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground))
    }

    // MARK: 数据

    private var title: String {
        kind == .any ? "地点" : kind.title
    }

    private func loadExisting() {
        guard let place = places.first(where: { $0.kind == kind }) else { return }
        let coordinate = CLLocationCoordinate2D(latitude: place.latitude, longitude: place.longitude)
        center = coordinate
        radius = min(max(place.radius, 100), 1000)
        camera = .region(
            MKCoordinateRegion(
                center: coordinate,
                span: MKCoordinateSpan(latitudeDelta: 0.008, longitudeDelta: 0.008)
            )
        )
    }

    private func locate() async {
        isLocating = true
        defer { isLocating = false }
        guard let coordinate = await currentLocation() else {
            message = "没能取到位置，检查「设置 → 隐私与安全性 → 定位服务」"
            return
        }
        let target = CLLocationCoordinate2D(latitude: coordinate.0, longitude: coordinate.1)
        center = target
        camera = .region(
            MKCoordinateRegion(
                center: target,
                span: MKCoordinateSpan(latitudeDelta: 0.008, longitudeDelta: 0.008)
            )
        )
        message = "已使用当前位置，可以再拖动微调"
    }

    private func save() {
        let raw = kind.rawValue
        if let existing = places.first(where: { $0.kindRaw == raw }) {
            existing.name = title
            existing.latitude = center.latitude
            existing.longitude = center.longitude
            existing.radius = radius
        } else {
            let place = SavedPlace(
                kindRaw: raw,
                name: title,
                latitude: center.latitude,
                longitude: center.longitude,
                radius: radius
            )
            context.insert(place)
        }
        try? context.save()
        dismiss()
    }
}

// MARK: - 预览

#Preview("地点编辑") {
    NavigationStack {
        PlaceEditorView(kind: .school, currentLocation: { (35.681236, 139.767125) })
    }
    .modelContainer(PreviewData.container)
}

#Preview("地点编辑 · 深色") {
    NavigationStack {
        PlaceEditorView(kind: .home)
    }
    .modelContainer(PreviewData.container)
    .preferredColorScheme(.dark)
}
