package app.meshmap.feature.server

import androidx.compose.runtime.Composable
import app.meshmap.design.Dialog

/** Вопрос про код или ссылку либо объяснение, почему они не подошли. */
@Composable
public fun LinkDialog(request: LinkRequest?, onConfirm: () -> Unit, onRetry: (String) -> Unit, onDismiss: () -> Unit) {
    when (request) {
        is LinkRequest.Join -> Dialog(
            title = "Войти в отряд «${request.squad}»?",
            text = "Отряд увидит ваш позывной и место на карте.",
            confirm = "Войти",
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
        is LinkRequest.Connect -> Dialog(
            title = "Подключить отряд к «${request.server}»?",
            text = when (val old = request.instead) {
                null -> "Компьютер увидит карту, игроков и метки. Остальным подключение придёт через Bluetooth."
                else -> "Он заменит сервер «$old» у всего отряда. Новый компьютер увидит карту, игроков и метки."
            },
            confirm = if (request.instead == null) "Подключить" else "Заменить",
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
        is LinkRequest.Failed -> if (request.problem == LinkProblem.NoAnswer) {
            Dialog(request.problem.title, request.problem.advice, "Попробовать ещё раз", { onRetry(request.code) }, onDismiss)
        } else {
            Dialog(request.problem.title, request.problem.advice, "Понятно", onDismiss, onDismiss, dismiss = null)
        }
        is LinkRequest.Connecting, null -> Unit
    }
}

internal val LinkProblem.title: String
    get() = when (this) {
        LinkProblem.NotACode -> "Это не код meshmap"
        LinkProblem.NoServer -> "Это не код сервера"
        LinkProblem.OtherSquad -> "Это другой отряд"
        LinkProblem.GameEnded -> "Отряд больше не действует"
        LinkProblem.LonelyComputer -> "Это код компьютера"
        LinkProblem.NoAnswer -> "Компьютер не отвечает"
    }

internal val LinkProblem.advice: String
    get() = when (this) {
        LinkProblem.NotACode -> "Нужен код или ссылка из meshmap на компьютере. Если они оттуда, обновите приложение."
        LinkProblem.NoServer -> "Нужен код или ссылка из meshmap на компьютере, а не код отряда с телефона."
        LinkProblem.OtherSquad -> "Подключить можно компьютер своего отряда или тот, где отряда ещё нет. Чтобы войти в другой отряд, сначала выйдите из своего."
        LinkProblem.GameEnded -> "Попросите новый код или ссылку."
        LinkProblem.LonelyComputer -> "Отряда на нём ещё нет. Создайте отряд на телефоне, потом подключите компьютер в настройках: «Сервер»."
        LinkProblem.NoAnswer -> "Проверьте, что meshmap на компьютере открыт и у телефона есть Wi-Fi или интернет."
    }
