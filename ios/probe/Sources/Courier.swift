import CryptoKit
import Foundation

/// Передаёт журнал на сервер отряда. Что не ушло сейчас, уйдёт в следующий раз.
@MainActor
final class Courier: ObservableObject {
    private static let linkKey = "link"
    private static let serverKey = "sent-server"
    private static let sentKey = "sent-bytes"
    /// Сервер берёт до 1 МБ, а сжатый журнал меньше исходного.
    private static let portion = 512 * 1024

    @Published private(set) var state = "нужна ссылка отряда"
    @Published private(set) var link: SquadLink?

    private let journal: Journal
    private let radio: Radio
    private var sending = false
    private var again = false
    /// Адрес, который ответил в прошлый раз, пробуем первым.
    private var lastGood: String?
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 15
        return URLSession(configuration: configuration)
    }()

    init(journal: Journal, radio: Radio) {
        self.journal = journal
        self.radio = radio
        if let saved = UserDefaults.standard.string(forKey: Self.linkKey) { use(saved) }
    }

    /// Человек открыл или вставил ссылку.
    func open(_ text: String) {
        guard use(text) else { return }
        UserDefaults.standard.set(text, forKey: Self.linkKey)
        journal.add(.server, "link_opened", "открыта ссылка отряда")
        send()
    }

    @discardableResult
    private func use(_ text: String) -> Bool {
        do {
            let link = try SquadLink(text)
            let store = UserDefaults.standard
            let server = link.serverKey.base64EncodedString()
            if store.string(forKey: Self.serverKey) != server {
                // Новый сервер прежних записей не видел.
                store.set(server, forKey: Self.serverKey)
                store.set(0, forKey: Self.sentKey)
            }
            lastGood = nil
            self.link = link
            state = "подключаюсь"
            radio.join(link.service)
            return true
        } catch {
            state = (error as? SquadLink.Problem ?? .foreign).rawValue
            return false
        }
    }

    func send() {
        guard let link else { return }
        guard !sending else {
            again = true
            return
        }
        sending = true
        Task {
            await deliver(link)
            sending = false
            if again {
                again = false
                send()
            }
        }
    }

    private func deliver(_ link: SquadLink) async {
        let store = UserDefaults.standard
        while true {
            let from = store.integer(forKey: Self.sentKey)
            let lines = journal.read(from: from, upTo: Self.portion)
            guard !lines.isEmpty else { return }
            guard let body = try? AES.GCM.seal(Gzip.pack(lines), using: link.filesKey).combined else { return }

            guard let answer = await post(body, link) else {
                state = "сервер не отвечает, повторю"
                return
            }
            // Пока ждали ответа, могли открыть другую ссылку.
            guard self.link?.serverKey == link.serverKey else { return }
            switch answer {
            case 204:
                store.set(from + lines.count, forKey: Self.sentKey)
                state = "отправлено в \(Date().formatted(date: .omitted, time: .shortened))"
            case 403:
                state = "код отряда сменился, откройте новую ссылку"
                return
            default:
                state = "сервер ответил \(answer), повторю"
                return
            }
        }
    }

    /// `nil`: ни один адрес не ответил.
    private func post(_ body: Data, _ link: SquadLink) async -> Int? {
        let addresses = [lastGood].compactMap { $0 } + link.addresses.filter { $0 != lastGood }
        for address in addresses {
            guard let url = URL(string: "\(address)/logs?player=\(radio.number)") else { continue }
            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            request.httpBody = body
            guard let (_, response) = try? await session.data(for: request),
                  let status = (response as? HTTPURLResponse)?.statusCode else { continue }
            // По этому адресу может оказаться чужая программа: наш сервер ответил бы 204 или 403.
            if status == 204 { lastGood = address }
            if [204, 403, 429].contains(status) { return status }
        }
        return nil
    }
}
