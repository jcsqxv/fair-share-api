import { useState, type ComponentProps } from 'react'

import { Html } from './Html'

type FieldProps = ComponentProps<'input'> & {
  id: string
  label: string
  help?: string
  /** What Keycloak says is wrong, or an empty string. */
  error?: string
}

/** An input with its label, help and error, which are read out with it. */
export function Field({ label, help, error, type, ...input }: FieldProps) {
  const [shown, setShown] = useState(false)
  const helpId = `${input.id}-help`
  const errorId = `${input.id}-error`
  const describedBy = [error && errorId, help && helpId].filter(Boolean)

  const control = (
    <input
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
            className="button is-small"
            aria-label={shown ? 'Hide password' : 'Show password'}
            aria-controls={input.id}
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
