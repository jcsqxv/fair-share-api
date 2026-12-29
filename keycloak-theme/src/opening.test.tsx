import { render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it } from 'vitest'

import html from '../index.html?raw'
import { Page } from './components/Page'
import css from './index.css?raw'
import { stylesheetLast } from './stylesheetLast'
import { getKcContextMock } from './test/showPage'

const opening = () => document.getElementById('opening')

beforeEach(() => {
  const page = new DOMParser().parseFromString(html, 'text/html')
  page.querySelectorAll('script').forEach((script) => script.remove())
  document.body.innerHTML = page.body.innerHTML
})
afterEach(() => {
  document.body.innerHTML = ''
})

it('says it is loading to screen readers, and shows blocks to everyone else', () => {
  expect(screen.getByRole('status')).toHaveTextContent('Loading…')
  expect(screen.getByRole('status')).toHaveClass('is-heard')
  expect(
    opening()!.querySelectorAll('[aria-hidden="true"] i').length,
  ).toBeGreaterThan(3)
  expect(
    screen.getByText('Still loading. Your connection may be slow.'),
  ).toBeInTheDocument()
})

it('waits 5 seconds before it mentions the connection', () => {
  expect(html).toMatch(/animation: opening-late 200ms 5s backwards/)
})

it('is as wide as the page, and grows with it on large screens', () => {
  const width = /--page-width: (\w+);/.exec(css)![1]
  expect(html).toContain(`max-width: ${width};`)
  expect(html).toContain(`(100% - ${width}) / 2`)

  const larger = /@media \(width >= \d+px\) \{\s*:root \{\s*font-size: [\d.]+%;/
  const collapsed = (text: string) => larger.exec(text)![0].replace(/\s+/g, ' ')
  expect(collapsed(html)).toBe(collapsed(css))
})

it('has the room at its sides that the page has', () => {
  const room = /--page-room: [^;]+;/.exec(css)![0]
  expect(html).toContain(room)
})

it('pulses only for people who don’t mind movement', () => {
  const [before, after] = html.split(
    '@media (prefers-reduced-motion: no-preference)',
  )
  expect(before).not.toContain('opening-pulse')
  expect(after).toContain('animation: opening-pulse')
})

it('uses the pages’ own colours', () => {
  const pageColors = css.match(/light-dark\([^;]+\)(?=;)/g)
  const used = html.match(/light-dark\([^;]+\)(?=;)/g)
  expect(used!.length).toBeGreaterThan(3)
  for (const color of used!) expect(pageColors).toContain(color)
})

it('makes way for the page', async () => {
  render(
    <Page
      kcContext={getKcContextMock({ pageId: 'login.ftl' })}
      title="Hello"
    />,
  )

  await screen.findByRole('heading', { name: 'Hello' })
  expect(opening()).toBeNull()
})

it('is not held back by the stylesheet, which comes after it', () => {
  const link = '<link rel="stylesheet" crossorigin href="/assets/a.css">'
  expect(
    stylesheetLast(
      `<head><link rel="icon" href="/a.svg">${link}</head><body><p></p></body>`,
    ),
  ).toBe(
    `<head><link rel="icon" href="/a.svg"></head><body><p></p>${link}</body>`,
  )
})
