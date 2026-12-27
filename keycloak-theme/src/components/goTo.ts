/** Opens an address in this tab. A file of its own, so tests can replace it. */
export function goTo(address: string) {
  window.location.assign(address)
}
