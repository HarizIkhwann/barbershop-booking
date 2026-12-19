import { useEffect, useState } from 'react'
import { ApiError, getJson } from './api'
import { clockTime, dateParts } from './shopTime'
import { STATUS } from './status'
import { Loading, Notice } from './ui'

type Summary = { status: string; serviceName: string; barberName: string; startsAt: string }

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

  if (failed) return <Notice tone="error" alert>{failed}</Notice>
  if (!summary) return <Loading>Looking up your booking…</Loading>
  return (
    <div className="paper" role="status">
      <h2>{STATUS[summary.status]}</h2>
      <div className="receipt">
        <strong>{summary.serviceName}</strong>
        <span>with {summary.barberName}</span>
        <span>
          {dateParts(summary.startsAt.slice(0, 10)).long}, {clockTime(summary.startsAt)}
        </span>
      </div>
      <div className="actions">
        <a className="btn quiet" href="/">
          Back to free times
        </a>
      </div>
    </div>
  )
}

export default BookingSummary
