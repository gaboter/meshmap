// Рамка с ручками: её рисуют и область офлайн-карты, и своя карта, которую двигают.

const REACH = 22

export const near = (a, b) => Math.hypot(a.x - b.x, a.y - b.y) < REACH

/** Внутри ли точка выпуклой рамки. */
export function inside(point, corners) {
  const sides = corners.map((from, at) => {
    const to = corners[(at + 1) % corners.length]
    return (to.x - from.x) * (point.y - from.y) - (to.y - from.y) * (point.x - from.x)
  })
  return sides.every(side => side >= 0) || sides.every(side => side <= 0)
}

export function paintFrame(context, corners, { dashed = false } = {}) {
  context.save()
  context.beginPath()
  corners.forEach(({ x, y }) => context.lineTo(x, y))
  context.closePath()
  context.strokeStyle = '#eceeea'
  context.lineWidth = 2
  if (dashed) context.setLineDash([8, 6])
  context.stroke()
  context.restore()
  corners.forEach(corner => paintHandle(context, corner, 14.5))
}

export function paintHandle(context, { x, y }, radius) {
  context.beginPath()
  context.arc(x, y, radius, 0, Math.PI * 2)
  context.fillStyle = '#eceeea'
  context.fill()
  context.strokeStyle = '#121414'
  context.lineWidth = 3
  context.stroke()
}
