import {
  useEffect,
  useRef,
  useState,
  type ComponentProps,
  type ReactNode,
} from 'react'

import { Html } from './Html'

type FieldProps = ComponentProps<'input'> & {
  id: string
  label: string
  help?: ReactNode
  /** What Keycloak says is wrong, or an empty string. */
  error?: string
}

/** An input with its label, help and error, which are read out with it. */
export function Field({ label, help, error, type, ...input }: FieldProps) {
  const [shown, setShown] = useState(false)
  const inputRef = useRef<HTMLInputElement>(null)

  // Sent as a password, so that the browser and password managers save it as
  // one and never keep it as ordinary text.
  useEffect(() => {
    const form = inputRef.current?.form
    if (!shown || !form) return
    const hide = () => setShown(false)
    form.addEventListener('submit', hide)
    return () => form.removeEventListener('submit', hide)
  }, [shown])

  const helpId = `${input.id}-help`
  const errorId = `${input.id}-error`
  const describedBy = [error && errorId, help && helpId].filter(Boolean)

  const control = (
    <input
      ref={inputRef}
      className="input"
      name={input.id}
      type={type === 'password' && shown ? 'text' : type}
      required
      aria-invalid={error ? true : undefined}
      aria-describedby={describedBy.join(' ') || undefined}
      {...input}
    />
  )

  return (
    <div className="field">
      <label className="label" htmlFor={input.id}>
        {label}
      </label>
      {type === 'password' ? (
        <div className="password">
          {control}
          <button
            type="button"
            className="show"
            aria-label={shown ? 'Hide password' : 'Show password'}
            aria-controls={input.id}
            // Clicking leaves the focus where it is, so typing goes on.
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => setShown(!shown)}
          >
            {shown ? 'Hide' : 'Show'}
          </button>
        </div>
      ) : (
        control
      )}
      {error && (
        <span id={errorId} className="error">
          <Html>{error}</Html>
        </span>
      )}
      {help && (
        <span id={helpId} className="help">
          {help}
        </span>
      )}
    </div>
  )
}
