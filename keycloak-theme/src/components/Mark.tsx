/** The logo's mark: one share fitted into the square of the whole. */
export type MarkState = 'whole' | 'apart' | 'broken'

const shapes = {
  whole: { viewBox: '0 0 100 100', rest: undefined, share: undefined },
  apart: {
    viewBox: '0 0 100 100',
    rest: 'translate(8 -8)',
    share: 'translate(-4 4)',
  },
  broken: {
    viewBox: '-6 -14 122 124',
    rest: 'rotate(9 100 0) translate(6 -4)',
    share: 'translate(-4 6)',
  },
}

export function Mark({ state = 'whole' }: { state?: MarkState }) {
  const { viewBox, rest, share } = shapes[state]
  return (
    <svg aria-hidden="true" viewBox={viewBox}>
      <path
        className="mark-whole"
        // The whole square under the share, or only the rest once they part.
        d={
          state === 'whole'
            ? 'M0 0H100V100H0Z'
            : 'M0 0H100V100H79.79A79.79 79.79 0 0 0 0 20.21Z'
        }
        transform={rest}
      />
      <path
        className="mark-share"
        d="M0 100V20.21A79.79 79.79 0 0 1 79.79 100Z"
        transform={share}
      />
    </svg>
  )
}
