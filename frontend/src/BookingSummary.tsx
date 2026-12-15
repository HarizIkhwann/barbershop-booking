import { useEffect, useState } from 'react'
import { ApiError, getJson } from './api'
import { clockTime, dateParts } from './shopTime'

type Summary = { status: string; serviceName: string; barberName: string; startsAt: string }

const STATUS: Record<string, string> = {
  PENDING_PAYMENT: 'We are confirming your payment.',
  CONFIRMED: 'Your booking is confirmed.',
  EXPIRED: 'This booking is not confirmed. If you paid, the shop will contact you about a refund.',
  COMPLETED: 'This visit is complete.',
  NO_SHOW: 'This booking was missed.',
}

/** How often and how long to wait for the payment to be verified. */
const CHECK_EVERY_MS = 2000
const CHECKS = 15

/** Shows one booking, asking again while payment is still being verified. */
function BookingSummary({ path }: { path: string }) {
  const [summary, setSummary] = useState<Summary>()
  const [failed, setFailed] = useState<string>()

  useEffect(() => {
    const controller = new AbortController()
    let timer: number | undefined
    let checks = 0
    const load = () =>
      getJson<Summary>(path, controller.signal)
        .then((next) => {
          setSummary(next)
          if (next.status === 'PENDING_PAYMENT' && ++checks < CHECKS) {
            timer = window.setTimeout(load, CHECK_EVERY_MS)
          }
        })
        .catch((error) => {
          if (controller.signal.aborted) return
          setFailed(
            error instanceof ApiError && error.status === 429
              ? 'Too many requests. Wait a minute, then reload the page.'
              : 'We could not find that booking. Check the link and reload the page.',
          )
        })
    load()
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [path])

  if (failed) return <p role="alert">{failed}</p>
  if (!summary) return <p role="status">Looking up your booking…</p>
  return (
    <div role="status">
      <h2>{STATUS[summary.status]}</h2>
      <p>
        {summary.serviceName} with {summary.barberName}
      </p>
      <p>
        {dateParts(summary.startsAt.slice(0, 10)).long}, {clockTime(summary.startsAt)}
      </p>
    </div>
  )
}

export default BookingSummary
