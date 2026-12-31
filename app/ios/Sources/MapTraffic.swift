import Foundation
import Meshmap

/// Стоит между MapLibre и интернетом: каждый запрос карты отдаёт общему коду, у того могут быть сохранённые плитки.
final class MapTraffic: URLProtocol {
    static var requests: MapRequests?

    /// Отменяет запрос. Пусто, если он ещё не начат или уже кончился.
    private var cancel: (() -> Void)?

    override class func canInit(with request: URLRequest) -> Bool {
        let scheme = request.url?.scheme?.lowercased()
        return scheme == "http" || scheme == "https"
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        guard let url = request.url, let requests = MapTraffic.requests else {
            return fail()
        }
        // Отвечать надо в том же потоке, где спросили. Заодно ответ не разминётся с отменой: она приходит туда же.
        let loop = CFRunLoopGetCurrent()
        cancel = requests.load(url: url.absoluteString) { [weak self] code, data in
            CFRunLoopPerformBlock(loop, CFRunLoopMode.defaultMode.rawValue) {
                self?.answer(code: code.intValue, data: data ?? Data())
            }
            CFRunLoopWakeUp(loop)
        }
    }

    override func stopLoading() {
        cancel?()
        cancel = nil
    }

    private func answer(code: Int, data: Data) {
        guard cancel != nil else { return }
        cancel = nil
        // Пустую плитку карта приняла бы за испорченную.
        let status = code == 200 && data.isEmpty ? 204 : code
        guard status > 0, let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: nil)
        else {
            return fail()
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }

    private func fail() {
        client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
    }
}
