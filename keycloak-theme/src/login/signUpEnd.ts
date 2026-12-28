import { useCallback, useEffect, useRef, useState } from 'react'

/*
 * Keycloak ends a sign-up when its link is opened in another browser, and lets
 * the person choose the password there. The page that waits asks now and then
 * whether that has happened. Asking only shows the step Keycloak is on, and
 * sends no email. Keycloak counts its 30 minutes anew each time, so the page
 * counts them itself and then stops asking.
 */
const EVERY = 5_000
const PATIENCE = 10_000
/** How long the realm keeps a sign-up (accessCodeLifespanUserAction). */
const LASTS = 30 * 60_000
/** Keycloak starts to count before the page does. */
const MARGIN = 60_000
const WAITING_SINCE = 'fairshare-sign-up-waiting-since'

/** Once the time is over, nothing tells whether the link was opened as well. */
export type SignUpEnd = 'opened elsewhere' | 'ran out'

/**
 * This page's address without the step it was shown for. Keycloak then shows
 * the step it is on now, which has changed if the link was opened in another tab.
 */
export function currentStep(): string {
  const address = new URL(window.location.href)
  address.searchParams.delete('execution')
  return address.href
}

/** Whether Keycloak has ended the sign-up. False as well without an answer. */
async function hasEnded(signal: AbortSignal): Promise<boolean> {
  try {
    const answer = await fetch(currentStep(), { cache: 'no-store', signal })
    const page = /"pageId":\s*"([^"]+?)(?:\.ftl)?"/.exec(await answer.text())
    // Keycloak offers to sign in if it can, and otherwise refuses the address.
    return (
      (answer.ok && page?.[1] === 'login') ||
      (answer.status === 400 && page?.[1] === 'error')
    )
  } catch {
    return false
  }
}

/**
 * When this tab began to wait, also after it was loaded again. Starting again
 * with another address keeps the tab_id, so the address counts too.
 */
function waitingSince(email = ''): number {
  const tabId = new URLSearchParams(window.location.search).get('tab_id')
  const signUp = `${tabId} ${email}`
  const now = Date.now()
  try {
    const [since, ofSignUp] = JSON.parse(
      sessionStorage.getItem(WAITING_SINCE) ?? '[]',
    )
    if (ofSignUp === signUp) return since
    sessionStorage.setItem(WAITING_SINCE, JSON.stringify([now, signUp]))
  } catch {
    // The browser keeps nothing for this site, so loading again starts anew.
  }
  return now
}

/** Notices that the sign-up is over. `look` does so at once. */
export function useSignUpEnd(email?: string) {
  const [end, setEnd] = useState<SignUpEnd>()
  const [since] = useState(() => waitingSince(email))
  const looking = useRef<AbortController>(undefined)

  const look = useCallback(async () => {
    looking.current?.abort()
    const mine = (looking.current = new AbortController())
    const timer = setTimeout(() => mine.abort(), PATIENCE)
    const ended = await hasEnded(mine.signal)
    clearTimeout(timer)
    if (looking.current === mine) looking.current = undefined
    if (!ended || mine.signal.aborted) return false
    const ranOut = Date.now() - since >= LASTS - MARGIN
    setEnd(ranOut ? 'ran out' : 'opened elsewhere')
    return true
  }, [since])

  useEffect(() => {
    if (end) return
    let timer: ReturnType<typeof setInterval> | undefined

    function lookUnlessOver() {
      if (Date.now() - since >= LASTS) setEnd('ran out')
      else if (!looking.current) void look()
    }
    function watch() {
      clearInterval(timer)
      if (document.visibilityState !== 'visible') looking.current?.abort()
      else timer = setInterval(lookUnlessOver, EVERY)
    }
    function onChange() {
      watch()
      if (document.visibilityState === 'visible') lookUnlessOver()
    }

    watch()
    document.addEventListener('visibilitychange', onChange)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', onChange)
      looking.current?.abort()
    }
  }, [end, look, since])

  return { end, look }
}
