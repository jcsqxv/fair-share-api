import { useEffect, useState } from 'react'

/*
 * Someone who signs up waits in one tab and opens the emailed link in another.
 * Keycloak gives both the same tab_id, and every other sign-up a different one.
 * The link's tab asks whether the first one is still open. Only the tab_id is
 * sent, never the email or the link.
 */
const CHANNEL = 'fairshare-sign-up'
const STARTED_HERE = 'fairshare-sign-up-started-here'
const PATIENCE = 500

type Message = { type: 'opened' | 'here'; tabId: string }

function signUpInAddress(): string | null {
  return new URLSearchParams(window.location.search).get('tab_id')
}

function openChannel(): BroadcastChannel | undefined {
  try {
    return new BroadcastChannel(CHANNEL)
  } catch {
    // An old browser, or one that keeps tabs apart.
    return undefined
  }
}

function startedHere(tabId: string): boolean {
  try {
    return sessionStorage.getItem(STARTED_HERE) === tabId
  } catch {
    return false
  }
}

/** Tells the link's tab that this one is open, each time it asks. */
function answerLinkTab(tabId: string, onAsked?: () => void) {
  const channel = openChannel()
  if (!channel) return
  channel.onmessage = ({ data }: MessageEvent<Message>) => {
    if (data.type !== 'opened' || data.tabId !== tabId) return
    channel.postMessage({ type: 'here', tabId } satisfies Message)
    onAsked?.()
  }
  return () => channel.close()
}

/** Makes this the tab to finish in. `onOpened` runs once the link is opened. */
export function useWaitForLink(onOpened: () => void) {
  useEffect(() => {
    const tabId = signUpInAddress()
    if (!tabId) return
    try {
      // Kept for the password page, which this tab shows next.
      sessionStorage.setItem(STARTED_HERE, tabId)
    } catch {
      // Then the password page asks, gets no answer and shows the form.
    }
    return answerLinkTab(tabId, onOpened)
  }, [onOpened])
}

/**
 * Where a new person chooses their password: in this tab, or in the one where
 * they signed up. Undefined until that tab has had time to answer.
 */
export function useWhereToFinish({
  isSignUp,
  isFirstLook,
}: {
  isSignUp: boolean
  /** Not after a mistake in the form, which shows that it belongs here. */
  isFirstLook: boolean
}): 'here' | 'elsewhere' | undefined {
  const [tabId] = useState(() => (isSignUp ? signUpInAddress() : null))
  const [asks] = useState(
    () => isFirstLook && tabId !== null && !startedHere(tabId),
  )
  const [place, setPlace] = useState<'here' | 'elsewhere' | undefined>(
    asks ? undefined : 'here',
  )

  useEffect(() => {
    if (!asks || !tabId) return
    const channel = openChannel()
    const timer = setTimeout(() => setPlace('here'), channel ? PATIENCE : 0)
    if (channel) {
      channel.onmessage = ({ data }: MessageEvent<Message>) => {
        if (data.type !== 'here' || data.tabId !== tabId) return
        clearTimeout(timer)
        setPlace('elsewhere')
      }
      channel.postMessage({ type: 'opened', tabId } satisfies Message)
    }
    return () => {
      clearTimeout(timer)
      channel?.close()
    }
  }, [asks, tabId])

  useEffect(() => {
    // For when the link's tab is loaded again.
    if (tabId && startedHere(tabId)) return answerLinkTab(tabId)
  }, [tabId])

  return place
}
