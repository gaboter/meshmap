pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "meshmap"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(
    // Приложение Android: точка входа и сборка всех частей вместе
    ":android",
    // Ядро на Rust за интерфейсом Kotlin
    ":engine",
    // Железо телефона
    ":bluetooth",
    ":location",
    // Интернет: одинаковый с виду на всех системах
    ":net",
    // Соединение с сервером отряда
    ":server",
    // Журнал ошибок
    ":journal",
    // Новые версии приложения на GitHub
    ":update",
    // Связывает ядро с железом и живёт в фоне
    ":session",
    // Настройки игрока
    ":preferences",
    // Общие части интерфейса
    ":design",
    ":geo",
    ":map",
    ":files",
    ":qr",
    // Свои карты, офлайн-карты и поиск места
    ":atlas",
    // Набор меток игрока
    ":markers",
    // Экраны
    ":feature:entry",
    ":feature:game",
    ":feature:maps",
    ":feature:tracks",
    ":feature:markers",
    ":feature:settings",
    ":feature:server",
    // Всё приложение: переходы между экранами. Общее для Android и iPhone
    ":shell",
    // Рисует все экраны в картинки на компьютере, без телефона
    ":preview",
)
