import { ProviderButton, type Provider } from '../components/ProviderButton'

type WaysInProps = {
  providers: Provider[]
  /** Whether they just left the form for an email. */
  cameBack: boolean
  onEmail: () => void
}

/** The first thing to choose: Google, or an email. */
export function WaysIn({ providers, cameBack, onEmail }: WaysInProps) {
  return (
    <div className="ways">
      {providers.map((provider) => (
        <ProviderButton key={provider.alias} provider={provider} />
      ))}
      <button
        type="button"
        className="button"
        autoFocus={cameBack}
        onClick={onEmail}
      >
        <svg aria-hidden="true" viewBox="0 0 24 24">
          <path
            d="M2 4.5h20v15H2zM2 6l10 8 10-8"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
          />
        </svg>
        Continue with email
      </button>
    </div>
  )
}
