import type { ReactNode } from 'react'
import BookingPage from './BookingPage'
import BookingSummary from './BookingSummary'

/** Three small addresses do not need a router. */
function App() {
  const { pathname, search } = window.location

  if (pathname === '/booking/success') {
    const sessionId = new URLSearchParams(search).get('session_id') ?? ''
    return (
      <Page title="Thank you">
        <BookingSummary path={`/api/bookings/status?sessionId=${encodeURIComponent(sessionId)}`} />
      </Page>
    )
  }
  if (pathname === '/booking/cancelled') {
    return (
      <Page title="Payment not finished">
        <p>You have not been charged. The time stays held for 10 minutes, then opens again.</p>
      </Page>
    )
  }
  if (pathname.startsWith('/manage/')) {
    return (
      <Page title="Your booking">
        <BookingSummary path={`/api/manage/${encodeURIComponent(pathname.slice('/manage/'.length))}`} />
      </Page>
    )
  }
  return <BookingPage />
}

function Page({ title, children }: { title: string; children: ReactNode }) {
  return (
    <>
      <div className="pole" aria-hidden="true" />
      <main>
        <header>
          <h1>{title}</h1>
        </header>
        {children}
        <p>
          <a href="/">Back to free times</a>
        </p>
      </main>
    </>
  )
}

export default App
