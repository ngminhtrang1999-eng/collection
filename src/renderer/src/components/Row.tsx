import { Children, useState, type ReactNode } from 'react'

export default function Row({
  title,
  children
}: {
  title: string
  children: ReactNode
}): JSX.Element {
  const [expanded, setExpanded] = useState(false)
  const n = Children.count(children)
  return (
    <section className="row">
      <div className="row-head">
        <h2 className="row-title">{title}</h2>
        <button
          className="btn ghost small row-toggle"
          aria-expanded={expanded}
          onClick={() => setExpanded((v) => !v)}
        >
          {expanded ? 'Thu gọn' : `Xem tất cả (${n})`}
        </button>
      </div>
      <div className={expanded ? 'row-grid' : 'row-scroller'}>{children}</div>
    </section>
  )
}
