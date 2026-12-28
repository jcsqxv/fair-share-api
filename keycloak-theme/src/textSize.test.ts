import { beforeEach, describe, expect, it } from 'vitest'

import html from '../index.html?raw'

const head = html.slice(0, html.indexOf('</head>'))
const script = [...head.matchAll(/<script>([\s\S]*?)<\/script>/g)]
  .map(([, code]) => code!)
  .find((code) => code.includes('-apple-system-body'))!

/** The size of the device's text, and what the browser starts from. */
let device: { chosen: number; usual: number; isPhone: boolean }
let style: {
  fontSize: string
  font: string
  setProperty: (name: string, value: string) => void
  removeProperty: (name: string) => void
}
let page: EventTarget & { visibilityState: string }
let tab: EventTarget

/** Runs the script of index.html as on an iPhone, where CSS knows the font. */
function open(change: Partial<typeof device> = {}) {
  Object.assign(device, change)
  const sizeNow = () => {
    if (style.font === '-apple-system-body') return device.chosen
    const percent = parseFloat(style.fontSize || '100')
    return (device.usual * percent) / 100
  }
  new Function(
    'CSS',
    'document',
    'getComputedStyle',
    'addEventListener',
    script,
  )(
    { supports: () => device.isPhone },
    Object.assign(page, { documentElement: { style } }),
    () => ({ fontSize: `${sizeNow()}px` }),
    tab.addEventListener.bind(tab),
  )
}

beforeEach(() => {
  device = { chosen: 17, usual: 16, isPhone: true }
  style = {
    fontSize: '',
    font: '',
    setProperty: (_, value) => (style.font = value),
    removeProperty: () => (style.font = ''),
  }
  page = Object.assign(new EventTarget(), { visibilityState: 'visible' })
  tab = new EventTarget()
})

describe('the text size on an iPhone or iPad', () => {
  it.each([
    [17, 100],
    [14, (100 * 14) / 17],
    [23, (100 * 23) / 17],
    [34, 200],
    [53, 200],
  ])('makes %s px of the device’s text %s%%', (chosen, percent) => {
    open({ chosen })
    expect(parseFloat(style.fontSize)).toBeCloseTo(percent, 5)
    // Nothing is left of the font it measured with.
    expect(style.font).toBe('')
  })

  it.each([
    ['a change while away', () => page],
    ['coming back to the page', () => tab],
  ])('follows %s', (_, target) => {
    open()
    device.chosen = 34
    const type = target() === page ? 'visibilitychange' : 'pageshow'
    target().dispatchEvent(new Event(type))
    expect(style.fontSize).toBe('200%')
  })

  it('waits until the page is seen again', () => {
    open()
    device.chosen = 34
    page.visibilityState = 'hidden'
    page.dispatchEvent(new Event('visibilitychange'))
    expect(style.fontSize).toBe('100%')
  })

  it('leaves the size alone where it can’t be measured', () => {
    open({ chosen: NaN })
    expect(style.fontSize).toBe('')
  })

  it('leaves the size to a browser that follows the device', () => {
    open({ chosen: 34, usual: 32 })
    expect(style.fontSize).toBe('')
  })

  it('leaves the size alone on a computer', () => {
    open({ chosen: 34, isPhone: false })
    expect(style.fontSize).toBe('')
  })
})

it('asks Android to follow the phone’s text size', () => {
  expect(head).toContain('<meta name="text-scale" content="scale" />')
})

it('has nothing in its head that Keycloak’s templates would read', () => {
  expect(head).not.toMatch(/\$\{|#\{|<[#@]|\[[#@=]/)
})
