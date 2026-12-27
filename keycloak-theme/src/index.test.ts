import { describe, expect, it } from 'vitest'

import css from './index.css?raw'

type Theme = 'light' | 'dark'

function color(name: string, theme: Theme): string {
  const value = new RegExp(`--${name}: ([^;]+);`).exec(css)?.[1] ?? ''
  if (/^#\w{6}$/.test(value)) return value
  const pair = /^light-dark\((#\w{6}), (#\w{6})\)$/.exec(value)
  const found = pair?.[theme === 'light' ? 1 : 2]
  if (!found) throw new Error(`No colour found for --${name}`)
  return found
}

// Relative luminance and contrast, as WCAG 2 defines them.
function luminance(hex: string): number {
  const [r = 0, g = 0, b = 0] = [1, 3, 5].map((start) => {
    const channel = parseInt(hex.slice(start, start + 2), 16) / 255
    return channel <= 0.04045
      ? channel / 12.92
      : ((channel + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

function contrast(a: string, b: string): number {
  const [dark = 0, light = 0] = [luminance(a), luminance(b)].sort(
    (x, y) => x - y,
  )
  return (light + 0.05) / (dark + 0.05)
}

describe.each<Theme>(['light', 'dark'])('%s theme', (theme) => {
  it.each([
    ['foreground', 'background'],
    ['foreground', 'muted'],
    ['foreground', 'settled'],
    ['muted-foreground', 'background'],
    ['muted-foreground', 'muted'],
    ['you-foreground', 'you'],
    ['you-foreground', 'you-hover'],
    ['you-foreground', 'you-pressed'],
    ['ink', 'problem'],
    ['selected-foreground', 'selected'],
  ])('%s is readable on %s', (text, behind) => {
    expect(
      contrast(color(text, theme), color(behind, theme)),
    ).toBeGreaterThanOrEqual(4.5)
  })

  // The line under a field needs 3:1 rather than the 4.5:1 of text.
  it('a field shows on the page', () => {
    expect(
      contrast(color('foreground', theme), color('muted', theme)),
    ).toBeGreaterThanOrEqual(3)
  })
})

it('loads nothing from another address', () => {
  expect(css).not.toMatch(/https?:/)
})
