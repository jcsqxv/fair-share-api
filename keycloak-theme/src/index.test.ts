import { describe, expect, it } from 'vitest'

import favicon from '../public/favicon.svg?raw'
import css from './index.css?raw'

type Theme = 'light' | 'dark'
type Rgb = [number, number, number]

const HEX = /^#(\w\w)(\w\w)(\w\w)$/
const SEE_THROUGH = /^rgb\((\d+) (\d+) (\d+) \/ (\d+)%\)$/

/** A colour as people see it: see-through ones are laid over the page. */
function color(name: string, theme: Theme): Rgb {
  const value = new RegExp(`--${name}:\\s*([^;]+);`).exec(css)?.[1] ?? ''
  const pair = /^light-dark\(\s*(.+?),\s*(.+?)\s*\)$/s.exec(value)
  const found = pair?.[theme === 'light' ? 1 : 2] ?? value

  const hex = HEX.exec(found)
  if (hex) return hex.slice(1).map((part) => parseInt(part, 16)) as Rgb
  const parts = SEE_THROUGH.exec(found)?.slice(1).map(Number)
  if (!parts) throw new Error(`No colour found for --${name}`)
  const share = parts[3]! / 100
  return color('background', theme).map(
    (behind, i) => parts[i]! * share + behind * (1 - share),
  ) as Rgb
}

// Relative luminance and contrast, as WCAG 2 defines them.
function luminance(rgb: Rgb): number {
  const [r = 0, g = 0, b = 0] = rgb.map((value) => {
    const channel = value / 255
    return channel <= 0.04045
      ? channel / 12.92
      : ((channel + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

function contrast(a: Rgb, b: Rgb): number {
  const [dark = 0, light = 0] = [luminance(a), luminance(b)].sort(
    (x, y) => x - y,
  )
  return (light + 0.05) / (dark + 0.05)
}

describe.each<Theme>(['light', 'dark'])('%s theme', (theme) => {
  it.each([
    ['foreground', 'background'],
    ['foreground', 'quiet'],
    ['foreground', 'settled'],
    ['foreground', 'problem'],
    ['muted-foreground', 'background'],
    ['muted-foreground', 'quiet'],
    ['muted-foreground', 'settled'],
    // The main button.
    ['background', 'foreground'],
    ['problem-text', 'problem'],
    ['problem-text', 'background'],
    ['waiting-text', 'waiting'],
  ])('%s is readable on %s', (text, behind) => {
    expect(
      contrast(color(text, theme), color(behind, theme)),
    ).toBeGreaterThanOrEqual(4.5)
  })

  // Lines and bars need 3:1 rather than the 4.5:1 of text.
  it.each([
    ['foreground', 'quiet'],
    ['problem-line', 'problem'],
    ['problem-line', 'background'],
  ])('a %s line shows on %s', (line, behind) => {
    expect(
      contrast(color(line, theme), color(behind, theme)),
    ).toBeGreaterThanOrEqual(3)
  })
})

it('is a dark grey in dark mode, not nearly black', () => {
  expect(color('background', 'dark')).toEqual([0x18, 0x18, 0x1c])
  expect(color('quiet', 'dark')).toEqual([0x22, 0x22, 0x28])
  expect(color('settled', 'dark')).toEqual([0x30, 0x30, 0x38])
  expect(color('line', 'dark')).toEqual([0x3b, 0x3b, 0x44])
})

it('has no colour left from the first design', () => {
  const components = import.meta.glob<string>('./**/*.tsx', {
    eager: true,
    query: '?raw',
    import: 'default',
  })
  const everything = [css, favicon, ...Object.values(components)].join()
  const old =
    /#(5b32e6|6a45f0|4a24c9|7551f4|3a189f|5731db|ffe14d|f5d645|f6ce2b|ddbb33|e4defb|372b62|1d1238|f4f1ff|f1eefb|241a3e|5a4f78|b9aeda|130c26)/gi
  expect(everything.match(old)).toBeNull()
})

it('uses only the weights the design has a job for', () => {
  const weights = [...css.matchAll(/font-weight: (\d+)/g)].map(([, n]) => n)
  // Everything else is 400, the browser's own. 900 is the name in the logo.
  expect([...new Set(weights)].sort()).toEqual(['500', '700', '900'])
})

it('loads nothing from another address', () => {
  expect(css).not.toMatch(/https?:/)
})
