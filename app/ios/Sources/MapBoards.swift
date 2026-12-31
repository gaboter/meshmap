import MapLibre
import Meshmap
import UIKit

/// Делает карты для общего кода. Нужен один на приложение: `MapBoardKt.mapBoards = MapLibreBoards()`.
final class MapLibreBoards: MapBoards {
    func setUpNetwork(requests: MapRequests) {
        MapTraffic.requests = requests
        let network: URLSessionConfiguration = MLNNetworkConfiguration.sharedManager.sessionConfiguration
        network.protocolClasses = [MapTraffic.self]
        MLNNetworkConfiguration.sharedManager.sessionConfiguration = network
        // Библиотека хранит плитки ещё и сама. Второе хранилище не нужно: оно отвечало бы вместо нашего.
        MLNOfflineStorage.shared.setMaximumAmbientCacheSize(0) { _ in }
    }

    func create(events: MapEvents, maxZoom: Double) -> MapBoard {
        MapLibreBoard(events: events, maxZoom: maxZoom)
    }
}

/// Карта MapLibre. Что рисовать и куда ехать, решает общий код, см. MapBoard.kt.
final class MapLibreBoard: NSObject, MapBoard {
    private static let noStyle = #"{"version":8,"sources":{},"layers":[]}"#

    /// Пустой стиль сразу: без него библиотека пошла бы в интернет за своим.
    private let map = EdgeAwareMap(frame: .zero, styleJSON: MapLibreBoard.noStyle)
    private var events: MapEvents?

    /// Фигуры разбираем не в главном потоке: при тысячах бойцов это заметно. Очередь одна, поэтому порядок не меняется.
    private let parsing = DispatchQueue(label: "app.meshmap.map.shapes", qos: .userInitiated)
    private var directionBeforeTurn: CLLocationDirection?

    init(events: MapEvents, maxZoom: Double) {
        self.events = events
        super.init()
        map.maximumZoomLevel = maxZoom
        map.showsCompassView = false
        map.showsLogoView = false
        map.showsAttributionButton = false
        map.isPitchEnabled = false
        map.isHapticFeedbackEnabled = false
        // Иначе середина карты сдвинется на высоту выреза и полосы внизу, а я стою посередине экрана.
        map.automaticallyAdjustsContentInset = false
        map.onLayout = { [weak self] in self?.events?.onResize() }
        map.delegate = self
        listenToFingers()
    }

    var view: UIView { map }
    var width: Double { Double(map.bounds.width) }
    var height: Double { Double(map.bounds.height) }

    var spot: MapSpot {
        let center = map.centerCoordinate
        return MapSpot(place: Place(lat: center.latitude, lon: center.longitude), zoom: map.zoomLevel, bearing: map.direction)
    }

    func close() {
        events = nil
        map.delegate = nil
        map.onLayout = nil
    }

    // MARK: Стиль

    func loadStyle(json: String) {
        map.styleJSON = json
    }

    func setGeoJson(source: String, json: String) {
        parsing.async { [weak self] in
            guard let shape = try? MLNShape(data: Data(json.utf8), encoding: String.Encoding.utf8.rawValue) else { return }
            DispatchQueue.main.async {
                (self?.map.style?.source(withIdentifier: source) as? MLNShapeSource)?.shape = shape
            }
        }
    }

    func setImage(name: String, image: UIImage) {
        map.style?.setImage(image, forName: name)
    }

    func removeImage(name: String) {
        map.style?.removeImage(forName: name)
    }

    func setVisible(layer: String, on: Bool) {
        map.style?.layer(withIdentifier: layer)?.isVisible = on
    }

    func setOpacity(layer: String, opacity: Double) {
        let value = NSExpression(forConstantValue: opacity)
        switch map.style?.layer(withIdentifier: layer) {
        case let raster as MLNRasterStyleLayer:
            raster.rasterOpacity = value
        case let fill as MLNFillStyleLayer:
            fill.fillOpacity = value
        case let line as MLNLineStyleLayer:
            line.lineOpacity = value
        case let circle as MLNCircleStyleLayer:
            circle.circleOpacity = value
            circle.circleStrokeOpacity = value
        case let symbol as MLNSymbolStyleLayer:
            symbol.iconOpacity = value
            symbol.textOpacity = value
        default:
            break
        }
    }

    // MARK: Свои карты игрока

    func addShapes(source: String) {
        add(MLNShapeSource(identifier: source, shape: nil, options: nil))
    }

    func addTiles(source: String, url: String, minZoom: Int32, maxZoom: Int32) {
        add(MLNRasterTileSource(identifier: source, tileURLTemplates: [url], options: [
            .tileSize: NSNumber(value: 256),
            .minimumZoomLevel: NSNumber(value: minZoom),
            .maximumZoomLevel: NSNumber(value: maxZoom),
        ]))
    }

    func addPicture(source: String, picture: UIImage, corners: [Place]) {
        guard corners.count == 4 else { return }
        let points = corners.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
        // У нас углы идут по часовой стрелке, у MapLibre против.
        let quad = MLNCoordinateQuad(topLeft: points[0], bottomLeft: points[3], bottomRight: points[2], topRight: points[1])
        add(MLNImageSource(identifier: source, coordinateQuad: quad, image: picture))
    }

    func addRaster(layer: String, source: String, below: String, fades: Bool) {
        guard let from = map.style?.source(withIdentifier: source) else { return }
        let raster = MLNRasterStyleLayer(identifier: layer, source: from)
        if !fades { raster.rasterFadeDuration = NSExpression(forConstantValue: 0) }
        insert(raster, below: below)
    }

    func addFill(layer: String, source: String, below: String) {
        guard let from = map.style?.source(withIdentifier: source) else { return }
        let fill = MLNFillStyleLayer(identifier: layer, source: from)
        fill.fillColor = NSExpression(forKeyPath: "fill")
        insert(fill, below: below)
    }

    func addLine(layer: String, source: String, below: String, round: Bool) {
        guard let from = map.style?.source(withIdentifier: source) else { return }
        let line = MLNLineStyleLayer(identifier: layer, source: from)
        line.lineColor = NSExpression(forKeyPath: "color")
        line.lineWidth = NSExpression(forKeyPath: "width")
        if round {
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
        }
        insert(line, below: below)
    }

    func addDot(layer: String, source: String, below: String) {
        guard let from = map.style?.source(withIdentifier: source) else { return }
        let circle = MLNCircleStyleLayer(identifier: layer, source: from)
        circle.circleRadius = NSExpression(forConstantValue: 5)
        circle.circleColor = NSExpression(forKeyPath: "color")
        circle.circleStrokeColor = NSExpression(forKeyPath: "halo")
        circle.circleStrokeWidth = NSExpression(forConstantValue: 2)
        insert(circle, below: below)
    }

    func addTitle(layer: String, source: String, below: String) {
        guard let from = map.style?.source(withIdentifier: source) else { return }
        let title = MLNSymbolStyleLayer(identifier: layer, source: from)
        title.text = NSExpression(forKeyPath: "title")
        title.textFontNames = NSExpression(forConstantValue: ["fira_sans_condensed_regular"])
        title.textFontSize = NSExpression(forConstantValue: 14)
        title.textColor = NSExpression(forKeyPath: "color")
        title.textHaloColor = NSExpression(forKeyPath: "halo")
        title.textHaloWidth = NSExpression(forConstantValue: 1.5)
        title.textAnchor = NSExpression(forConstantValue: "left")
        title.textOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 0.7, dy: 0)))
        insert(title, below: below)
    }

    func removeLayer(layer: String) {
        guard let style = map.style, let old = style.layer(withIdentifier: layer) else { return }
        style.removeLayer(old)
    }

    func removeSource(source: String) {
        guard let style = map.style, let old = style.source(withIdentifier: source) else { return }
        style.removeSource(old)
    }

    /// Второй источник с тем же именем уронил бы приложение, поэтому сначала проверяем.
    private func add(_ source: MLNSource) {
        guard let style = map.style, style.source(withIdentifier: source.identifier) == nil else { return }
        style.addSource(source)
    }

    private func insert(_ layer: MLNStyleLayer, below: String) {
        guard let style = map.style, style.layer(withIdentifier: layer.identifier) == nil,
              let above = style.layer(withIdentifier: below) else { return }
        style.insertLayer(layer, below: above)
    }

    // MARK: Камера

    func jump(to: MapSpot) {
        map.setCenter(to.center, zoomLevel: to.zoom, direction: to.bearing, animated: false)
    }

    func ease(to: MapSpot, seconds: Double, onEnd: @escaping () -> Void) {
        // Такой же ход, как у MapLibre на Android.
        let curve = CAMediaTimingFunction(controlPoints: 0, 0, 0.25, 1)
        map.setCamera(camera(to), withDuration: seconds, animationTimingFunction: curve, completionHandler: { onEnd() })
    }

    func fly(to: MapSpot, seconds: Double, onEnd: @escaping () -> Void) {
        map.fly(to: camera(to), withDuration: seconds, completionHandler: { onEnd() })
    }

    private func camera(_ to: MapSpot) -> MLNMapCamera {
        // Плавно двигать карту можно только по высоте камеры, а не по масштабу.
        let altitude = MLNAltitudeForZoomLevel(to.zoom, 0, to.place.lat, map.frame.size)
        return MLNMapCamera(lookingAtCenter: to.center, altitude: altitude, pitch: 0, heading: to.bearing)
    }

    // MARK: Пальцы

    /// Жесты карты распознаёт MapLibre, мы только узнаём о них вместе с ней.
    private func listenToFingers() {
        let own = map.gestureRecognizers ?? []
        for gesture in own {
            if let pan = gesture as? UIPanGestureRecognizer {
                // Два пальца это наклон, он выключен.
                if pan.maximumNumberOfTouches == 1 { pan.addTarget(self, action: #selector(dragged)) }
            } else if gesture is UIPinchGestureRecognizer || gesture is UILongPressGestureRecognizer {
                // Долгое нажатие у MapLibre это масштаб одним пальцем.
                gesture.addTarget(self, action: #selector(pinched))
            } else if gesture is UIRotationGestureRecognizer {
                gesture.addTarget(self, action: #selector(turned))
            }
        }
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        // Двойное нажатие приближает карту, и первое из двух ничего открывать не должно.
        for gesture in own where gesture is UITapGestureRecognizer { tap.require(toFail: gesture) }
        map.addGestureRecognizer(tap)
        map.addGestureRecognizer(UILongPressGestureRecognizer(target: self, action: #selector(longPressed)))
    }

    @objc private func dragged(_ gesture: UIPanGestureRecognizer) {
        if gesture.state == .began { events?.onDrag() }
    }

    @objc private func pinched(_ gesture: UIGestureRecognizer) {
        switch gesture.state {
        case .began: events?.onPinch(on: true)
        case .ended, .cancelled, .failed: events?.onPinch(on: false)
        default: break
        }
    }

    /// При щипке пальцы всегда немного проворачиваются, но карту MapLibre из-за этого не крутит. Поэтому смотрим на неё саму.
    @objc private func turned(_ gesture: UIRotationGestureRecognizer) {
        if gesture.state == .began {
            directionBeforeTurn = map.direction
        } else if let before = directionBeforeTurn, abs(map.direction - before) > 0.1 {
            directionBeforeTurn = nil
            events?.onTurn()
        }
    }

    @objc private func tapped(_ gesture: UITapGestureRecognizer) {
        let point = gesture.location(in: map)
        events?.onTap(x: Double(point.x), y: Double(point.y))
    }

    @objc private func longPressed(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began else { return }
        let point = gesture.location(in: map)
        events?.onLongPress(x: Double(point.x), y: Double(point.y))
    }
}

extension MapLibreBoard: MLNMapViewDelegate {
    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        // Бойцы сдвигаются каждую секунду, и на каждый сдвиг карта ещё треть секунды рисовала бы плавное появление значков.
        style.performsPlacementTransitions = false
        events?.onStyleLoaded()
    }

    func mapViewRegionIsChanging(_ mapView: MLNMapView) {
        events?.onMove()
    }

    func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
        events?.onMove()
    }

    /// Ненужные картинки убирает общий код. Если их уберёт ещё и карта, он об этом не узнает.
    func mapView(_ mapView: MLNMapView, shouldRemoveStyleImage imageName: String) -> Bool {
        false
    }
}

private extension MapSpot {
    var center: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: place.lat, longitude: place.lon) }
}

/// Движение пальца от края экрана достаётся телефону: оно вызывает шторку или уводит из приложения. Нажатия у края работают как обычно.
/// То же, что `yieldToSystemGestures` в общем коде: туда касания карты не попадают.
private final class EdgeAwareMap: MLNMapView {
    private static let edge: CGFloat = 24
    var onLayout: (() -> Void)?

    override func layoutSubviews() {
        super.layoutSubviews()
        if window != nil && !bounds.isEmpty { onLayout?() }
    }

    override func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
        if let pan = gesture as? UIPanGestureRecognizer, let window, !calmArea(of: window).contains(start(of: pan, in: window)) {
            return false
        }
        return super.gestureRecognizerShouldBegin(gesture)
    }

    private func start(of pan: UIPanGestureRecognizer, in window: UIWindow) -> CGPoint {
        let now = pan.location(in: window)
        let shift = pan.translation(in: window)
        return CGPoint(x: now.x - shift.x, y: now.y - shift.y)
    }

    /// Окно без полос, от которых начинаются жесты телефона. По бокам они бывают, только когда телефон лежит.
    private func calmArea(of window: UIWindow) -> CGRect {
        let safe = window.safeAreaInsets
        let side = window.bounds.width > window.bounds.height ? Self.edge : 0
        return window.bounds.inset(by: UIEdgeInsets(
            top: max(safe.top, Self.edge),
            left: max(safe.left, side),
            bottom: max(safe.bottom, Self.edge),
            right: max(safe.right, side)
        ))
    }
}
