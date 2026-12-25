// Цвета бойцов и их состояний.

/** Те же цвета и в том же порядке, что в телефоне: app/preferences/UnitColor.kt. По сети ходит номер. */
const UNITS = ['#3f6ae8', '#0a94e0', '#007890', '#009c9c', '#3c9c6c', '#488400', '#908440', '#6c786c',
  '#9c8478', '#787890', '#fc3c9c', '#c024a8', '#9c6078', '#a878d8', '#8a3cfc']
const [WOUNDED, DEAD] = ['#f5b740', '#d8322a']

export const TEXT = '#eceeea'
export const OUTLINE = '#0b0d0d'

/** Номера идут по кругу: любой номер означает какой-то цвет. */
export const unitColor = number => UNITS[number % UNITS.length]

/** Цвета состояний по порядку: жив, ранен, мёртв. Живой своего цвета. */
export const vitalsColors = number => [unitColor(number), WOUNDED, DEAD]

/** Слова живого обычного цвета: не всякий цвет бойца читается на тёмном. */
export const wordsColor = vitals => ({ wounded: WOUNDED, dead: DEAD })[vitals] ?? TEXT
