import type { ReactNode } from 'react'

type NoticeProps = {
  tone?: 'info' | 'waiting' | 'problem'
  title?: ReactNode
  children?: ReactNode
}

export function Notice({ tone = 'info', title, children }: NoticeProps) {
  return (
    <div
      role={tone === 'problem' ? 'alert' : 'status'}
      className={tone === 'info' ? 'notice' : `notice is-${tone}`}
    >
      {title && <b>{title}</b>}
      {children}
    </div>
  )
}
