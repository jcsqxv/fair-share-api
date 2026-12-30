import { Field } from '../../components/Field'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'

type YourNameContext = PageContext<'idp-review-user-profile.ftl'>

/** Whether a name is all that Google left out. */
export function lacksOnlyAName({
  messagesPerField,
  profile: { attributesByName },
}: YourNameContext): boolean {
  const { firstName, ...others } = attributesByName
  return (
    firstName !== undefined &&
    Object.values(others).every(
      ({ name, required, value }) =>
        !messagesPerField.existsError(name) && Boolean(value || !required),
    )
  )
}

export function YourName({ kcContext }: { kcContext: YourNameContext }) {
  const { messagesPerField, profile, url } = kcContext
  const { firstName, ...others } = profile.attributesByName
  // Before anything was sent, only the missing name itself is wrong.
  const error = messagesPerField.getFirstError('firstName')

  return (
    <Page
      kcContext={kcContext}
      title="What’s your name?"
      lead="Google didn’t give us one."
    >
      <form action={url.loginAction} method="post">
        <Field
          id="firstName"
          label="Your name"
          help="What people in your groups see"
          type="text"
          autoComplete="name"
          defaultValue={firstName?.value}
          error={error}
          autoFocus
        />
        {/* Keycloak wants everything back. */}
        {Object.values(others).map(({ name, value }) => (
          <input key={name} type="hidden" name={name} value={value ?? ''} />
        ))}
        <button type="submit" className="button is-main">
          Continue
        </button>
      </form>
    </Page>
  )
}
