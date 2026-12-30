import { useEffect, useState } from 'react'

/** Marks the step in the browser's history that shows the form. */
type Step = { isEmailForm?: boolean } | null

const isOnForm = (step: Step) => step?.isEmailForm === true

/**
 * Whether the form for an email shows, or the choice between it and Google
 * before that. Opening the form loads nothing, but the browser's Back button
 * returns to the choice, and loading the page again keeps the form.
 */
export function useEmailForm({
  hasChoice,
  startsOpen,
}: {
  /** Whether there is another way at all. */
  hasChoice: boolean
  /** Such as after a mistake in the form. */
  startsOpen: boolean
}) {
  const [isChosen, setChosen] = useState(
    () => startsOpen || isOnForm(window.history.state),
  )
  const [cameBack, setCameBack] = useState(false)

  useEffect(() => {
    if (!hasChoice) return
    const onMove = ({ state }: PopStateEvent) => {
      setChosen(isOnForm(state))
      setCameBack(!isOnForm(state))
    }
    window.addEventListener('popstate', onMove)
    return () => window.removeEventListener('popstate', onMove)
  }, [hasChoice])

  return {
    isOpen: !hasChoice || isChosen,
    /** Whether they left the form, so the focus goes to where they were. */
    cameBack,
    open() {
      window.history.pushState({ isEmailForm: true } satisfies Step, '')
      setChosen(true)
    },
    close() {
      if (isOnForm(window.history.state)) window.history.back()
      else {
        setChosen(false)
        setCameBack(true)
      }
    },
  }
}
