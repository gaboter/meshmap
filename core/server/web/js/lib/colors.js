// Цвета бойцов и состояний. Внутри страницы цвет это число 0xRRGGBB: таким его берёт видеокарта.

/** Те же цвета и в том же порядке, что в телефоне: app/design/UnitColor.kt. По сети ходит номер. */
const READY = [0xd8322a, 0xf07a22, 0xf5b740, 0x4cc38a, 0x009c9c, 0x5cc4f5, 0x3f6ae8, 0x8a3cfc, 0xfc3c9c, 0xa0683c]

export const TEXT = '#eceeea'
export const PANEL = '#141616'
export const OUTLINE = '#0b0d0d'

/** Готовые номера идут по кругу: любой номер означает какой-то цвет. */
export const colorOf = paint => (paint.type === 'own' ? paint.rgb : READY[paint.number % READY.length])

export const css = color => `#${color.toString(16).padStart(6, '0')}`

const [BLACK, WHITE] = [0x0b0d0d, 0xffffff]
/** Разницу в контрасте меньше этой глаз не замечает. */
const ALIKE = 1.1

/** Рисунок поверх `color`: чёрный или белый, смотря какой лучше видно. Из почти равных белый. */
export const inkOn = color => css(contrast(BLACK, color) >= contrast(WHITE, color) * ALIKE ? BLACK : WHITE)

/** Контраст по формуле WCAG. */
function contrast(one, other) {
  const [dark, light] = [brightness(one), brightness(other)].sort((a, b) => a - b)
  return (light + 0.05) / (dark + 0.05)
}

function brightness(color) {
  const [red, green, blue] = [color >> 16, (color >> 8) & 255, color & 255].map(part => {
    const share = part / 255
    return share <= 0.04045 ? share / 12.92 : ((share + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue
}
