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

    /// Идёт после [testWalk]: отряд уже есть.
    func testWalkFurther() throws {
        app.launch()
        XCTAssertTrue(find("Настройки").waitForExistence(timeout: 30), "Карта не открылась")
        Thread.sleep(forTimeInterval: 8)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.45, dy: 0.4)).press(forDuration: 1.5)
        Thread.sleep(forTimeInterval: 1)
        shot("Долгое нажатие")
        if find("Медик").exists {
            tap("Медик")
            Thread.sleep(forTimeInterval: 2)
            shot("Метка на карте")
        }

        tap("Настройки")
        tap("Треки")
        tap("Записать трек")
        Thread.sleep(forTimeInterval: 5)
        shot("Трек пишется")
        tap("Назад")

        tap("Карта")
        tap("Спутник")
        tap("Офлайн-карты")
        tap("Выбрать участок")
        Thread.sleep(forTimeInterval: 6)
        shot("Участок")
        tap("Скачать")
        Thread.sleep(forTimeInterval: 30)
        shot("Участок скачан")
        tap("Назад")
        tap("Мои карты")
        tap("Добавить карту")
        shot("Какую карту добавить")
        tap("Файл карты")
        Thread.sleep(forTimeInterval: 15)
        shot("Выбор файла")
        close()
        tap("Назад")
        tap("Назад")
        tap("Назад")

        tap("Отряд")
        tap("Код отряда")
        tap("Поделиться")
        Thread.sleep(forTimeInterval: 4)
        shot("Поделиться")
        close()
        tap("Назад")
        tap("Сервер")
        tap("Сканировать код")
        answerPhone()
        Thread.sleep(forTimeInterval: 2)
        shot("Сканер")
        readCodeFromGallery()
        tap("Отмена")

        // Испорченная ссылка: приложение должно открыться и объяснить, что не так.
        app.open(try XCTUnwrap(URL(string: "meshmap://open#test")))
        Thread.sleep(forTimeInterval: 4)
        shot("Открыли по ссылке")
        XCTAssertTrue(find("Это не код meshmap").exists, "Ссылка не дошла до приложения")
        tap("Понятно")

        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 12)
        app.activate()
        Thread.sleep(forTimeInterval: 4)
        shot("Вернулись")
    }

    /// В галерее симулятора свои снимки и наш код из check/code.png. Какой из них наш, заранее не известно.
    private func readCodeFromGallery() {
        for number in 0 ..< 8 {
            tap("Галерея")
            // В первый раз галерея симулятора открывается долго.
            let photos = app.images.matching(identifier: "PXGGridLayout-Info")
            let opened = photos.firstMatch.waitForExistence(timeout: 60)
            if number == 0 { shot("Галерея") }
            // Если система назовёт снимки иначе, в журнале будет видно, как.
            guard opened, number < photos.count else { print(app.debugDescription); break }
            photos.element(boundBy: number).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            Thread.sleep(forTimeInterval: 4)
            if find("Это не код meshmap").exists { return shot("Код из галереи прочитан") }
        }
        shot("Код из галереи не прочитан")
        close()
        XCTFail("Код со снимка не прочитался")
    }

    /// Закрывает системное окно: кнопкой, а если её нет, то движением вниз.
    private func close() {
        let names = ["Close", "Cancel", "Закрыть", "Отменить", "Отмена"]
        let buttons = app.buttons.matching(NSPredicate(format: "label IN %@", names))
        _ = buttons.firstMatch.waitForExistence(timeout: 3)
        // Под системным окном бывает и наша «Отмена», до неё не дотянуться.
        if let button = buttons.allElementsBoundByIndex.first(where: \.isHittable) { button.tap() } else { app.swipeDown(velocity: .fast) }
        Thread.sleep(forTimeInterval: 2)
    }

    private func find(_ name: String) -> XCUIElement {
        let named = NSPredicate(format: "label == %@ OR label BEGINSWITH %@", name, name + ",")
        // У строки с кнопкой бывает такая же подпись, а нажимать надо кнопку.
        let button = app.buttons.matching(named).firstMatch
        return button.exists ? button : app.descendants(matching: .any).matching(named).firstMatch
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
