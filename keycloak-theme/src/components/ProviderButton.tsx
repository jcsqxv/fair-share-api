import { GoogleMark } from './GoogleMark'

export type Provider = { alias: string; displayName: string; loginUrl: string }

type ProviderButtonProps = {
  provider: Provider
  /** For a page with nothing else to press. */
  isMain?: boolean
}

/** Another way to sign in, such as Google. */
export function ProviderButton({ provider, isMain }: ProviderButtonProps) {
  const isGoogle = provider.alias === 'google'
  const looks = ['button', isMain && 'is-main', isGoogle && 'is-google']
  return (
    <a className={looks.filter(Boolean).join(' ')} href={provider.loginUrl}>
      {isGoogle && <GoogleMark />}
      Continue with {provider.displayName}
    </a>
  )
}
