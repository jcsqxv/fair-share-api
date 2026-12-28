/*
 * The theme's own checks, made before a form is sent. They take the place of the
 * browser's pop-ups, which come in the browser's language and look. Keycloak
 * checks everything again afterwards.
 */

/** Keycloak asks for these whenever a page has them. */
const ALWAYS_NEEDED = [
  'username',
  'email',
  'password',
  'password-new',
  'password-confirm',
]

/** Loose on purpose: something, an @, and something after it. */
const EMAIL = /.@./

function asksForEmail({ type, inputMode, name }: HTMLInputElement) {
  return type === 'email' || inputMode === 'email' || name === 'email'
}

/** As Keycloak sees it: nothing but spaces and control characters. */
function isBlank(value: string) {
  return [...value].every((character) => character <= ' ')
}

function mistakeIn(input: HTMLInputElement): string | undefined {
  const { name, type, value } = input
  const password = type === 'password' || name.startsWith('password')
  if (password ? isBlank(value) : !value.trim()) {
    if (password) return 'Enter your password.'
    if (asksForEmail(input)) return 'Enter your email.'
    return name === 'firstName' ? 'Enter your name.' : 'Fill this in.'
  }
  if (asksForEmail(input) && !EMAIL.test(value.trim()))
    return 'That isn’t an email address.'
  // Keycloak counts as JavaScript does, so an emoji is two for both.
  const least = Number(input.dataset.minLength)
  if (value.length < least) {
    const count = value.length === 1 ? 'character' : 'characters'
    return `That’s ${value.length} ${count}. Use at least ${least}.`
  }
}

function isChecked(element: Element): element is HTMLInputElement {
  return (
    element instanceof HTMLInputElement &&
    !element.disabled &&
    !element.readOnly &&
    !['hidden', 'checkbox', 'radio', 'submit', 'button'].includes(
      element.type,
    ) &&
    // A password that is being shown has the type "text".
    (element.required || ALWAYS_NEEDED.includes(element.name))
  )
}

/** Takes back what is shown under a field, when there is something. */
const shown = new WeakMap<HTMLInputElement, () => void>()

function clear(input: HTMLInputElement) {
  shown.get(input)?.()
  shown.delete(input)
}

function show(input: HTMLInputElement, mistake: string) {
  clear(input)
  const before = ['aria-invalid', 'aria-describedby'].map(
    (name) => [name, input.getAttribute(name)] as const,
  )
  // What Keycloak said about what was sent last time makes way.
  const old = [
    ...(input.closest('.field')?.querySelectorAll<HTMLElement>('.error') ?? []),
  ].filter((element) => !element.hidden)
  old.forEach((element) => (element.hidden = true))

  const error = document.createElement('span')
  error.id = `${input.id || input.name}-check`
  error.className = 'error'
  error.textContent = mistake
  ;(input.closest('.password') ?? input).after(error)

  const described = (input.getAttribute('aria-describedby') ?? '')
    .split(' ')
    .filter((id) => id && !old.some((element) => element.id === id))
  input.setAttribute('aria-describedby', [error.id, ...described].join(' '))
  input.setAttribute('aria-invalid', 'true')

  shown.set(input, () => {
    error.remove()
    old.forEach((element) => (element.hidden = false))
    for (const [name, value] of before)
      if (value === null) input.removeAttribute(name)
      else input.setAttribute(name, value)
  })
}

/** Runs before the browser's own check, which would show its pop-up. */
function onClick({ target }: Event) {
  const button = target instanceof Element && target.closest('button, input')
  if (
    (button instanceof HTMLButtonElement ||
      button instanceof HTMLInputElement) &&
    button.type === 'submit' &&
    button.form
  )
    button.form.noValidate = true
}

function onSubmit(event: SubmitEvent) {
  const form = event.target
  const { submitter } = event
  if (!(form instanceof HTMLFormElement)) return
  // Such as Cancel, which sends nothing that was typed.
  if (submitter?.hasAttribute('formnovalidate')) return

  let first: HTMLInputElement | undefined
  for (const input of [...form.elements].filter(isChecked)) {
    const mistake = mistakeIn(input)
    if (!mistake) clear(input)
    else {
      show(input, mistake)
      first ??= input
    }
  }
  if (!first) return
  event.preventDefault()
  // The page's own handlers would get ready for a form that isn't going.
  event.stopPropagation()
  // Focus that is there already would not be read out again.
  if (document.activeElement === first) first.blur()
  first.focus()
}

function onInput({ target }: Event) {
  if (target instanceof HTMLInputElement) clear(target)
}

/** Checks every form on the page. Returns how to stop. */
export function checkForms() {
  document.addEventListener('click', onClick, true)
  document.addEventListener('submit', onSubmit, true)
  document.addEventListener('input', onInput, true)
  return () => {
    document.removeEventListener('click', onClick, true)
    document.removeEventListener('submit', onSubmit, true)
    document.removeEventListener('input', onInput, true)
  }
}
