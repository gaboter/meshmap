// Маленькая замена React: экран описывают целиком, а меняется только то, что изменилось.

const SVG = 'http://www.w3.org/2000/svg'
const SVG_TAGS = new Set(['svg', 'use', 'path', 'g', 'circle', 'text', 'image'])

/** Описание элемента. В `props`: свойства, `onClick` и другие события, `key` для списков, `ref` получает сам элемент. */
export function h(tag, props, ...children) {
  const inside = children.flat(Infinity).filter(child => child != null && child !== false && child !== true)
  return { tag, props: props ?? {}, children: inside.map(child => (typeof child === 'object' ? child : { text: String(child) })) }
}

/** Приводит содержимое `parent` к описанию `next`. */
export function render(parent, next) {
  parent.shown = patch(parent, parent.shown ?? [], [next].flat(Infinity).filter(Boolean))
}

function patch(parent, old, next) {
  const free = new Set(old)
  const known = new Map(old.filter(node => node.props?.key != null).map(node => [node.props.key, node]))
  let place = 0
  for (const node of next) {
    const key = node.props?.key
    const twin = key != null ? known.get(key) : old.find(other => free.has(other) && alike(other, node))
    if (twin && free.has(twin) && alike(twin, node)) {
      free.delete(twin)
      update(twin, node)
    } else {
      create(node)
    }
    if (parent.childNodes[place] !== node.el) parent.insertBefore(node.el, parent.childNodes[place] ?? null)
    place++
  }
  free.forEach(node => node.el.remove())
  return next
}

const alike = (a, b) => a.tag === b.tag && a.props?.key === b.props?.key

function create(node) {
  if (node.tag === undefined) {
    node.el = document.createTextNode(node.text)
    return
  }
  node.el = SVG_TAGS.has(node.tag) ? document.createElementNS(SVG, node.tag) : document.createElement(node.tag)
  setProps(node.el, {}, node.props)
  node.children = patch(node.el, [], node.children)
  node.props.ref?.(node.el)
}

function update(old, node) {
  node.el = old.el
  if (node.tag === undefined) {
    if (old.text !== node.text) node.el.data = node.text
    return
  }
  setProps(node.el, old.props, node.props)
  node.children = patch(node.el, old.children, node.children)
  node.props.ref?.(node.el)
}

function setProps(el, old, next) {
  for (const name of new Set([...Object.keys(old), ...Object.keys(next)])) {
    const value = next[name]
    if (name === 'key' || name === 'ref' || name === 'autofocus') continue
    // Ответ обработчика отбрасываем: `false` отменил бы само действие браузера.
    if (name.startsWith('on')) el[name.toLowerCase()] = value ? event => void value(event) : null
    else if (name === 'value') el.value !== (value ?? '') && (el.value = value ?? '')
    else if (value === old[name]) continue
    else if (value == null || value === false) el.removeAttribute(name)
    else el.setAttribute(name, value === true ? '' : value)
  }
  if (next.autofocus && !old.autofocus) queueMicrotask(() => el.focus())
}
