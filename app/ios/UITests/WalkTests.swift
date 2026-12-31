import XCTest

/// Проходит по приложению, как игрок, и снимает каждый экран. Снимки лежат в отчёте прогона.
final class WalkTests: XCTestCase {
    private let app = XCUIApplication()
    private let phone = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() {
        continueAfterFailure = true
    }

    func testWalk() throws {
        app.launch()
        type("Проверка", then: "Сохранить")
        shot("Первый экран")

        tap("Мои отряды")
        shot("Мои отряды")
        tap("Назад")

        tap("Создать отряд")
        type("Лис", then: "Создать")
        XCTAssertTrue(find("Поделиться").waitForExistence(timeout: 20), "Код отряда не открылся")
        shot("Код отряда")
        tap("Назад")

        XCTAssertTrue(find("Настройки").waitForExistence(timeout: 20), "Карта не открылась")
        answerPhone()
        // Плиткам карты нужно время.
        Thread.sleep(forTimeInterval: 12)
        shot("Карта")
        tap("Ближе")
        tap("Ближе")
        Thread.sleep(forTimeInterval: 5)
        shot("Карта ближе")
        app.swipeLeft()
        Thread.sleep(forTimeInterval: 4)
        shot("Карта сдвинута")
        tap("Где я")
        Thread.sleep(forTimeInterval: 3)
        shot("Карта на мне")

        tap("Настройки")
        shot("Настройки")
        for section in ["Карта", "Треки", "Метки", "Отряд", "Интерфейс"] {
            tap(section)
            shot("Раздел \(section)")
            tap("Назад")
        }

        tap("Карта")
        for page in ["Мои карты", "Офлайн-карты"] {
            tap(page)
            shot(page)
            tap("Назад")
        }
        tap("Назад")

        tap("Отряд")
        for page in ["Сервер", "Код отряда"] {
            tap(page)
            shot("Отряд, \(page)")
            tap("Назад")
        }
        tap("Назад")

        tap("Интерфейс")
        tap("Светлая")
        shot("Светлая тема")
        tap("Назад")
        tap("Назад")
        Thread.sleep(forTimeInterval: 6)
        shot("Карта днём")

        XCUIDevice.shared.orientation = .landscapeLeft
        Thread.sleep(forTimeInterval: 4)
        shot("Карта горизонтально")
        tap("Настройки")
        shot("Настройки горизонтально")
        XCUIDevice.shared.orientation = .portrait

        // Игра переживает перезапуск.
        app.terminate()
        app.launch()
        XCTAssertTrue(find("Где я").waitForExistence(timeout: 30), "После перезапуска карта не открылась")
        Thread.sleep(forTimeInterval: 6)
        shot("После перезапуска")
    }

    private func find(_ name: String) -> XCUIElement {
        let named = NSPredicate(format: "label == %@ OR label BEGINSWITH %@", name, name + ",")
        return app.descendants(matching: .any).matching(named).firstMatch
    }

    private func tap(_ name: String, line: UInt = #line) {
        let button = find(name)
        guard button.waitForExistence(timeout: 10) else {
            shot("Нет кнопки \(name)")
            return XCTFail("Нет кнопки «\(name)»", line: line)
        }
        // Середина, а не сам элемент: Compose не всегда помечает кнопку доступной для нажатия.
        button.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        Thread.sleep(forTimeInterval: 1)
    }

    private func type(_ text: String, then button: String) {
        Thread.sleep(forTimeInterval: 3)
        answerPhone()
        shot("Ввод, \(button)")
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "elementType IN %@", [
            XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue,
        ])).firstMatch
        if field.waitForExistence(timeout: 10) { field.tap() }
        app.typeText(text)
        tap(button)
    }

    /// Вопросы самого iPhone: уведомления, место, Bluetooth.
    private func answerPhone() {
        for _ in 0 ..< 4 {
            let yes = phone.alerts.buttons.matching(NSPredicate(
                format: "label IN %@", ["Allow", "Allow While Using App", "OK", "Разрешить", "При использовании приложения"]
            )).firstMatch
            guard yes.waitForExistence(timeout: 2) else { return }
            shot("Вопрос телефона")
            yes.tap()
        }
    }

    private func shot(_ name: String) {
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = name
        picture.lifetime = .keepAlways
        add(picture)
    }
}
