// Код и ссылка в отряд.
import { post, wish } from '../lib/api.js'
import { change, state, tell } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Button, Hint, IconButton, QrCode } from '../ui/controls.js'

export async function copyLink() {
  await navigator.clipboard.writeText(state.server.link)
  if (state.server.linkChanged) post('/api/server/link-seen').catch(() => {})
  tell('Ссылка скопирована.')
}

/** Код и ссылка вместе с честным ответом, дойдёт ли по ним телефон. Нерабочий код не показываем. */
export function Invitation(side) {
  const { reach, qr, link, hadPhones } = state.server
  if (reach === 'onlyHere') return Obstacle('Телефоны сюда не попадут', 'Сервер виден только этому компьютеру. Подключите его к Wi-Fi или к роутеру кабелем, и код появится.')
  return [
    (reach === 'noRule' || reach === 'forbidden') && Closed(reach),
    QrCode(qr, side),
    h('div', { class: 'options' }, Button('Скопировать ссылку', 'link', copyLink, { kind: 'main', disabled: !link }),
      IconButton('code', 'Код на весь экран', () => change({ fullCode: true }), { kind: 'middle' })),
    !hadPhones && Hint('Ни один телефон ещё не подключался.'),
  ]
}

const Obstacle = (title, text, button) => h('section', { class: 'obstacle', key: 'obstacle' }, h('b', null, title), h('p', null, text), button)

const Closed = reach =>
  Obstacle('Windows не пускает телефоны',
    reach === 'forbidden'
      ? 'В брандмауэре стоит запрет для meshmap. Кнопка снимет его и пустит телефоны, но только из этой сети. Windows попросит подтвердить.'
      : 'Брандмауэр закрывает вход. Кнопка разрешит его только для meshmap и только телефонам из этой сети. Windows попросит подтвердить.',
    Button(state.asking ? 'Ответьте в окне Windows' : 'Разрешить', null, allow, { disabled: state.asking }))

async function allow() {
  change({ asking: true })
  if (await wish(post('/api/server/allow-phones'))) tell('Теперь телефоны из этой сети могут подключиться.')
  change({ asking: false })
}

/** С5а: код видно всем, кто стоит вокруг компьютера. */
export const FullCode = () =>
  h('div', { class: 'fullcode', key: 'fullcode' },
    IconButton('close', 'Закрыть', () => change({ fullCode: false }), { kind: 'large', big: true }),
    QrCode(state.server.qr, Math.min(800, innerHeight - 160)),
    'Настройки → Сервер → Сканировать код')
