package app.meshmap.session

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionAuthenticationRequired
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
import platform.UserNotifications.UNNotificationDefaultActionIdentifier
import platform.UserNotifications.UNNotificationDismissActionIdentifier
import platform.UserNotifications.UNNotificationInterruptionLevel
import platform.UserNotifications.UNNotificationPresentationOptionNone
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** [buttons]: номер и надпись. [loud]: включить экран и прозвучать, иначе уведомление тихо ложится в список. */
public data class Note(val title: String, val text: String, val buttons: List<Pair<String, String>> = emptyList(), val loud: Boolean = false)

/**
 * Местные уведомления. Слушатель нажатий у системы один на всё приложение, поэтому и объект один.
 *
 * Впервые обратиться к нему надо, пока приложение запускается: иначе нажатие, которое его и запустило, пропадёт.
 */
public object Notifications {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private val visible = MutableStateFlow(true)
    private val pressed = Channel<String>(Channel.UNLIMITED)

    /** Система держит его слабой ссылкой. */
    private val listener = Listener { pressed.trySend(it) }

    /** Приложение на экране. */
    public val onScreen: StateFlow<Boolean> = visible

    /** Номер кнопки, на которую нажали. */
    internal val presses: Flow<String> = pressed.receiveAsFlow()

    init {
        center.delegate = listener
        val events = NSNotificationCenter.defaultCenter
        events.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) { visible.value = true }
        events.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { visible.value = false }
        // Систему спрашивать можно только в главном потоке. Запустить приложение она может и без экрана.
        dispatch_async(dispatch_get_main_queue()) {
            visible.value = UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground
        }
    }

    /** Спросить разрешение. Второй раз система не спрашивает. */
    public fun ask() {
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> }
    }

    /**
     * Держит уведомление [id] таким, как последнее из [notes], пока приложения нет на экране. `null`: убрать.
     * Обновляет изредка: каждое обновление система кладёт в список заново.
     */
    public suspend fun follow(id: String, notes: Flow<Note?>) {
        var shownAt: TimeMark? = null
        combine(notes, visible) { note, visible -> note.takeUnless { visible } }.distinctUntilChanged().collectLatest { note ->
            if (note == null) {
                hide(id)
                shownAt = null
            } else {
                shownAt?.let { delay(PAUSE - it.elapsedNow()) }
                show(id, note)
                shownAt = TimeSource.Monotonic.markNow()
            }
        }
    }

    internal fun clear() {
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
    }

    private fun hide(id: String) {
        center.removePendingNotificationRequestsWithIdentifiers(listOf(id))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(id))
    }

    private fun show(id: String, note: Note) {
        val content = UNMutableNotificationContent().apply {
            setTitle(note.title)
            setBody(note.text)
            if (note.loud) {
                setSound(UNNotificationSound.defaultSound())
            } else {
                setInterruptionLevel(UNNotificationInterruptionLevel.UNNotificationInterruptionLevelPassive)
            }
            if (note.buttons.isNotEmpty()) {
                setButtons(id, note.buttons)
                setCategoryIdentifier(id)
            }
        }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(id, content, trigger = null), withCompletionHandler = null)
    }

    /** Случайное нажатие через карман ничего не меняет: сначала телефон надо разблокировать. Кнопки есть только у уведомления игры. */
    private fun setButtons(category: String, buttons: List<Pair<String, String>>) {
        val actions = buttons.map { (id, title) ->
            UNNotificationAction.actionWithIdentifier(id, title, UNNotificationActionOptionAuthenticationRequired)
        }
        center.setNotificationCategories(
            setOf(UNNotificationCategory.categoryWithIdentifier(category, actions, emptyList<String>(), UNNotificationCategoryOptionNone)),
        )
    }

    private val PAUSE = 10.seconds
}

private class Listener(private val onPress: (String) -> Unit) : NSObject(), UNUserNotificationCenterDelegateProtocol {
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        willPresentNotification: UNNotification,
        withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
    ) = withCompletionHandler(UNNotificationPresentationOptionNone)

    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        didReceiveNotificationResponse: UNNotificationResponse,
        withCompletionHandler: () -> Unit,
    ) {
        // Нажатие на само уведомление просто открывает приложение там, где его оставили.
        val action = didReceiveNotificationResponse.actionIdentifier
        if (action != UNNotificationDefaultActionIdentifier && action != UNNotificationDismissActionIdentifier) onPress(action)
        withCompletionHandler()
    }
}
