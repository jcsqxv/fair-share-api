/**
 * Moves the built stylesheet to the end of the page. In the head, the browser
 * draws nothing until it has arrived, not even the blocks in index.html.
 */
export function stylesheetLast(html: string): string {
  const links = html.match(/<link rel="stylesheet"[^>]*>/g) ?? []
  return links
    .reduce((rest, link) => rest.replace(link, ''), html)
    .replace('</body>', () => `${links.join('')}</body>`)
}
