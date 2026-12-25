package app.meshmap.feature.entry

import androidx.compose.runtime.Composable
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.qr.CodeScanner

@Composable
public fun ScanScreen(problem: CodeProblem?, onCode: (String) -> Unit, onBack: () -> Unit) {
    CodeScanner(onCode, onBack) {
        if (problem == null) Label("Наведите на код", style = MeshmapTheme.type.title) else Problem(problem)
    }
}

/** Что не так с кодом и, если этого мало, что делать. */
@Composable
private fun Problem(problem: CodeProblem) {
    val title = when (problem) {
        CodeProblem.NotSquad -> "Это не код отряда"
        CodeProblem.NewerVersion -> "Обновите приложение"
        CodeProblem.GameEnded -> "Отряд больше не действует"
        CodeProblem.LonelyComputer -> "Это код компьютера"
    }
    Label(title, style = MeshmapTheme.type.title, color = MeshmapTheme.colors.enemy)
    if (problem == CodeProblem.LonelyComputer) {
        Label("Сначала создайте отряд, потом подключите его в настройках: Сервер", color = MeshmapTheme.colors.textSecondary, maxLines = 4)
    }
}
