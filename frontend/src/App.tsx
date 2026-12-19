import BookingPage from './BookingPage'
import BookingSummary from './BookingSummary'
import ManagePage from './ManagePage'
import PaymentCancelled from './PaymentCancelled'
import StaffPage from './StaffPage'
import { Shell } from './ui'

/** A few small addresses do not need a router. */
function App() {
  const { pathname, search } = window.location

  if (pathname === '/booking/success') {
    const sessionId = new URLSearchParams(search).get('session_id') ?? ''
    return (
      <Shell title="Thank you">
        <BookingSummary path={`/api/bookings/status?sessionId=${encodeURIComponent(sessionId)}`} />
      </Shell>
    )
  }
  if (pathname === '/booking/cancelled') {
    return (
      <Shell title="Payment not finished">
        <PaymentCancelled />
      </Shell>
    )
  }
  if (pathname.startsWith('/manage/')) {
    return (
      <Shell title="Your booking">
        <ManagePage token={pathname.slice('/manage/'.length)} />
      </Shell>
    )
  }
  if (pathname === '/staff') {
    return (
      <Shell title="Staff" wide>
        <StaffPage />
      </Shell>
    )
  }
  return (
    <Shell wide>
      <BookingPage />
    </Shell>
  )
}

export default App
