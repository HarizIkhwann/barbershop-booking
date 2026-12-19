import { useEffect, type ReactNode } from 'react'

/** Page frame shared by every screen: brand bar, content, footer. */
export function Shell({ title, children, wide }: { title?: string; children: ReactNode; wide?: boolean }) {
  // Each screen names itself in the tab and to screen readers.
  useEffect(() => {
    document.title = title ? `${title} · Barbershop` : 'Book a haircut · Barbershop'
  }, [title])
  return (
    <>
      <a className="skip" href="#content">
        Skip to content
      </a>
      <header className="bar">
        <div className="bar-inner">
          <a className="brand" href="/">
            <span className="mark" aria-hidden="true" />
            Barbershop
          </a>
          <nav aria-label="Main">
            <a href="/">Book</a>
            <a href="/staff">Staff</a>
          </nav>
        </div>
      </header>
      <main id="content" className={wide ? 'wide' : undefined}>
        {title && <h1>{title}</h1>}
        {children}
      </main>
      <footer className="foot">Portfolio project. Payments run in Stripe test mode.</footer>
    </>
  )
}

export function Notice({
  tone = 'info',
  children,
  alert,
}: {
  tone?: 'info' | 'error' | 'success'
  children: ReactNode
  alert?: boolean
}) {
  return (
    <div className={`notice ${tone}`} role={alert ? 'alert' : 'status'}>
      {children}
    </div>
  )
}

export function Loading({ children }: { children: string }) {
  return (
    <p className="loading" role="status">
      <span className="spinner" aria-hidden="true" />
      {children}
    </p>
  )
}

export function Badge({ tone, children }: { tone: 'ok' | 'neutral' | 'bad' | 'warn'; children: ReactNode }) {
  return <span className={`badge ${tone}`}>{children}</span>
}

export function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
    </label>
  )
}

export function Steps({ current, labels }: { current: number; labels: string[] }) {
  return (
    <ol className="steps" aria-label="Progress">
      {labels.map((label, i) => (
        <li
          key={label}
          className={i < current ? 'done' : i === current ? 'now' : undefined}
          aria-current={i === current ? 'step' : undefined}
        >
          <span className="dot" aria-hidden="true">
            {i < current ? '✓' : i + 1}
          </span>
          <span className="step-name">
            {label}
            {i < current && <span className="sr"> (done)</span>}
          </span>
        </li>
      ))}
    </ol>
  )
}
