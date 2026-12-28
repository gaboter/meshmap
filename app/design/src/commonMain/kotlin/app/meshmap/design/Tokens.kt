package app.meshmap.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.meshmap.engine.Paint

/** Цвета из переменных Figma. Имена те же. */
@Immutable
public data class Palette(
    val night: Boolean,
    /** Там, где карты нет. */
    val outside: Color,
    /** Лес на карте. Под образцами цветов лежит он, чтобы цвет было видно как в игре. */
    val forest: Color,
    val contour: Color,
    /** Окна, которые выезжают поверх карты. */
    val panel: Color,
    /** Кнопки и плашки, которые лежат прямо на карте. */
    val float: Color,
    val raised: Color,
    /** Главная кнопка и всё выбранное: ночью белое, днём почти чёрное. */
    val active: Color,
    val pressed: Color,
    val window: Color,
    val scrim: Color,
    val hairline: Color,
    /** Край белых кнопок и строк: днём они почти не отличаются от фона. Ночью линии нет. */
    val edge: Color,
    val strong: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textOnActive: Color,
    /** Обводка знаков на карте и заливка меток. */
    val outline: Color,
    /** Синий интерфейса. От моего цвета не зависит. */
    val accent: Color,
    /** Мой знак и мой след. Цвет выбирает игрок, здесь стоит запасной. */
    val self: Paint = UnitColor.Teal.paint,
    /** Отряд на заставке. На карте у каждого бойца свой цвет, [UnitColor]. */
    val team: Color,
    /** Чёрный рисунок поверх цвета, в обеих темах. */
    val ink: Color = Color(0xFF0B0D0D),
    /** Красная заливка опасных кнопок. На ней всё белое, [onDead]. */
    val dead: Color,
    val onDead: Color,
    /** Враги, ошибки и текст опасных действий. */
    val enemy: Color,
    val help: Color,
    val own: Color,
    /** Связь, спутники и пульс: ярче, чем [own] и [help], которыми пишут текст. */
    val good: Color,
    val medium: Color,
    val shadowClose: Shadow,
    val shadowWide: Shadow,
)

internal val NightPalette = Palette(
    night = true,
    outside = Color(0xFF121414),
    forest = Color(0xFF202423),
    contour = Color(0xFF6A6F68),
    panel = Color(0xF0141616),
    float = Color(0xF0141616),
    raised = Color(0xFF262A29),
    active = Color(0xFFECEEEA),
    pressed = Color(0xFF3E4443),
    window = Color(0xFF121414),
    scrim = Color(0xB80B0D0D),
    hairline = Color(0x1FECEEEA),
    edge = Color.Transparent,
    strong = Color(0x73ECEEEA),
    text = Color(0xFFECEEEA),
    textSecondary = Color(0xFFA9AFAB),
    textMuted = Color(0xFF8B918D),
    textOnActive = Color(0xFF141616),
    outline = Color(0xFF0B0D0D),
    accent = Color(0xFF5BB8F5),
    team = Color(0xFF5BB8F5),
    dead = Color(0xFFD8322A),
    onDead = Color(0xFFFFFFFF),
    enemy = Color(0xFFF26352),
    help = Color(0xFFF5B740),
    own = Color(0xFF4CC38A),
    good = Color(0xFF4CC38A),
    medium = Color(0xFFF5B740),
    shadowClose = Shadow(radius = 7.dp, color = Color(0x33000000), offset = DpOffset(0.dp, 2.dp)),
    shadowWide = Shadow(radius = 6.dp, color = Color(0x33000000), spread = 2.dp, offset = DpOffset(0.dp, 2.dp)),
)

internal val DayPalette = Palette(
    night = false,
    outside = Color(0xFFECEFF2),
    forest = Color(0xFFD3EACB),
    contour = Color(0xFF7C8A74),
    panel = Color(0xFFF6F7F9),
    float = Color(0xFFFFFFFF),
    raised = Color(0xFFFFFFFF),
    active = Color(0xFF15191E),
    pressed = Color(0xFFD8DEE6),
    window = Color(0xFFF6F7F9),
    scrim = Color(0x731A2430),
    hairline = Color(0x291A2430),
    edge = Color(0x291A2430),
    strong = Color(0x8C1A2430),
    text = Color(0xFF1A2027),
    textSecondary = Color(0xFF48525D),
    textMuted = Color(0xFF66707C),
    textOnActive = Color(0xFFFFFFFF),
    outline = Color(0xFFFFFFFF),
    accent = Color(0xFF0062AD),
    team = Color(0xFF0062AD),
    dead = Color(0xFFDC2F26),
    onDead = Color(0xFFFFFFFF),
    enemy = Color(0xFFCC2A1F),
    help = Color(0xFFB35900),
    own = Color(0xFF00703F),
    good = Color(0xFF00A152),
    medium = Color(0xFFD87400),
    shadowClose = Shadow(radius = 2.dp, color = Color(0x241F3A5C), offset = DpOffset(0.dp, 1.dp)),
    shadowWide = Shadow(radius = 14.dp, color = Color(0x1F1F3A5C), offset = DpOffset(0.dp, 4.dp)),
)

public object Space {
    public val xs: Dp = 4.dp
    public val s: Dp = 8.dp
    public val m: Dp = 12.dp
    public val l: Dp = 16.dp
    public val xl: Dp = 24.dp
}

public object Radius {
    public val control: Dp = 6.dp
    public val panel: Dp = 8.dp
}

public object Size {
    /** Меньше делать нельзя: в перчатке не попасть. */
    public val touch: Dp = 64.dp
    public val mainButton: Dp = 80.dp
    public val wideButton: Dp = 88.dp
    public val icon: Dp = 24.dp
    public val iconLarge: Dp = 32.dp
    public val iconMain: Dp = 40.dp
    /** Ширина окна сбоку в горизонтальном виде. */
    public val sidePanel: Dp = 362.dp
    /** Ширина шторки, когда она стоит справа. */
    public val sheet: Dp = 360.dp
    /** Колонка разделов в горизонтальном виде. */
    public val column: Dp = 256.dp
    /** Ширина QR в горизонтальном виде. */
    public val code: Dp = 260.dp
    /** Картинка карты в списке. */
    public val thumbnail: Dp = 64.dp
}
