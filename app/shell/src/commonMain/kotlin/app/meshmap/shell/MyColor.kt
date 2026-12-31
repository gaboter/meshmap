package app.meshmap.shell

import app.meshmap.engine.Event
import app.meshmap.preferences.UserPreferences
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Цвет выбирают в настройках, а отряду о нём рассказывает ядро. Тот же самый цвет оно второй раз не рассылает. */
public suspend fun shareMyColor(preferences: UserPreferences, session: GameSession): Unit =
    preferences.settings.map { it.color }.distinctUntilChanged().collect { session.request(Event.SetColor(it)) }
