// Подписи ищут место, где никого не закрывают, как в телефоне: LabelLayout.kt.

const SIGN_HALF = 16

/** Стороны по удобству, `angle` в градусах от верха экрана. */
const SIDES = [
  { angle: 90, place: ({ x, y }, gap, { width, height }) => ({ x: x + gap, y: y - height / 2, width, height }) },
  { angle: 270, place: ({ x, y }, gap, { width, height }) => ({ x: x - gap - width, y: y - height / 2, width, height }) },
  { angle: 180, place: ({ x, y }, gap, { width, height }) => ({ x: x - width / 2, y: y + gap, width, height }) },
  { angle: 0, place: ({ x, y }, gap, { width, height }) => ({ x: x - width / 2, y: y - gap - height, width, height }) },
]

const GAP = 15
/** Нос капли смотрит на подпись. */
const NOSE_GAP = 21
/** Косинус угла между носом и подписью, при котором нос до неё достаёт. */
const NOSE_NEAR = 0.6

/** У выбранного подпись стоит за кругом. */
const RING_GAP = 36

/** От середины знака до подписи с этой стороны. */
function gapOf({ heading, selected }, angle) {
  if (selected) return RING_GAP
  const nose = heading != null && Math.cos(((heading - angle) * Math.PI) / 180) > NOSE_NEAR
  return nose ? NOSE_GAP : GAP
}

const aroundSign = ({ x, y }) => ({ x: x - SIGN_HALF, y: y - SIGN_HALF, width: SIGN_HALF * 2, height: SIGN_HALF * 2 })
const overlap = (a, b) => a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height

/** Кто раньше в списке, тот раньше выбирает. Кому места не нашлось, остаётся без подписи: знаки важнее. */
export function placeLabels(signs, others = []) {
  const taken = [...signs, ...others].map(aroundSign)
  return signs.map((sign, index) => {
    if (!sign.label) return null
    const free = place => taken.every((rect, other) => other === index || !overlap(rect, place))
    const place = SIDES.map(({ angle, place }) => place(sign, gapOf(sign, angle), sign.label)).find(free) ?? null
    if (place) taken.push(place)
    return place
  })
}
