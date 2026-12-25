package app.meshmap.feature.server

import androidx.compose.runtime.Composable
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.qr.CodeScanner

/** Камера ждёт код с экрана компьютера. */
@Composable
public fun ScanServerScreen(problem: LinkProblem?, onCode: (String) -> Unit, onBack: () -> Unit) {
    CodeScanner(onCode, onBack) {
        if (problem == null) {
            Label("Наведите на код на компьютере", style = MeshmapTheme.type.title, maxLines = 2)
        } else {
            Label(problem.title, style = MeshmapTheme.type.title, color = MeshmapTheme.colors.enemy, maxLines = 2)
            Label(problem.advice, color = MeshmapTheme.colors.textSecondary, maxLines = 5)
        }
    }
}
