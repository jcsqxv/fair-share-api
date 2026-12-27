const blocks = [
  { tone: 'you', shape: 'M0 100A100 100 0 0 1 100 0V100Z' },
  { tone: 'other', shape: 'M50 0A50 50 0 1 1 49.9 0Z' },
  {
    tone: 'waiting',
    shape: 'M0 50A50 50 0 0 1 100 50ZM0 100A50 50 0 0 1 100 100Z',
  },
  {
    tone: 'settled',
    shape: 'M0 100V50A50 50 0 0 1 100 50V100H68V50A18 18 0 0 0 32 50V100Z',
  },
]

/** The app's blocks and shapes, as decoration beside the form. */
export function Blocks() {
  return (
    <div className="blocks" aria-hidden="true">
      {blocks.map(({ tone, shape }) => (
        <div key={tone} className={`block is-${tone}`}>
          <svg viewBox="0 0 100 100">
            <path d={shape} />
          </svg>
        </div>
      ))}
    </div>
  )
}
