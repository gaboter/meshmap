package app.meshmap.shell

import app.meshmap.design.openLink

/** Поставить себя само приложение на iPhone не может: открываем страницу новой версии в Safari. */
public object SafariInstaller : UpdateInstaller {
    override fun install(path: String): Unit = openLink(path)
}
