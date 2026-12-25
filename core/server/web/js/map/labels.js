// Подписи ищут место, где никого не закрывают, как в телефоне: LabelLayout.kt.

const SIGN_HALF = 16

const SIDES = [
  ({ x, y, gap }, { width, height }) => ({ x: x + gap, y: y - height / 2, width, height }),
  ({ x, y, gap }, { width, height }) => ({ x: x - gap - width, y: y - height / 2, width, height }),
  ({ x, y, gap }, { width, height }) => ({ x: x - width / 2, y: y + gap, width, height }),
  ({ x, y, gap }, { width, height }) => ({ x: x - width / 2, y: y - gap - height, width, height }),
]

const aroundSign = ({ x, y }) => ({ x: x - SIGN_HALF, y: y - SIGN_HALF, width: SIGN_HALF * 2, height: SIGN_HALF * 2 })
const overlap = (a, b) => a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height

/** Кто раньше в списке, тот раньше выбирает. Кому места не нашлось, остаётся без подписи: знаки важнее. */
export function placeLabels(signs, others = []) {
  const taken = [...signs, ...others].map(aroundSign)
  return signs.map((sign, index) => {
    if (!sign.label) return null
    const free = place => taken.every((rect, other) => other === index || !overlap(rect, place))
    const place = SIDES.map(side => side(sign, sign.label)).find(free) ?? null
    if (place) taken.push(place)
    return place
  })
}
