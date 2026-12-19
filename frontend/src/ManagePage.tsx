import { useCallback, useEffect, useState } from 'react'
import { ApiError, getJson } from './api'
import Reschedule, { type Manage } from './Reschedule'
import { clockTime, dateParts } from './shopTime'
import { STATUS } from './status'
import { Loading, Notice } from './ui'

/** The secret-link page: the booking, and a way to move it while that is allowed. */
function ManagePage({ token }: { token: string }) {
  const [booking, setBooking] = useState<Manage>()
  const [failed, setFailed] = useState<string>()
  const [changing, setChanging] = useState(false)
  const [moved, setMoved] = useState(false)

  const load = useCallback(
    (signal?: AbortSignal) =>
      getJson<Manage>(`/api/manage/${encodeURIComponent(token)}`, signal)
        .then(setBooking)
        .catch((error) => {
          if (signal?.aborted) return
          setFailed(
            error instanceof ApiError && error.status === 429
              ? 'Too many requests. Wait a minute, then reload the page.'
              : 'We could not find that booking. Check the link and reload the page.',
          )
        }),
    [token],
  )

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [load])

  if (failed) return <Notice tone="error" alert>{failed}</Notice>
  if (!booking) return <Loading>Looking up your booking…</Loading>

  return (
    <>
      <div className="paper" role="status">
        <h2>{moved ? 'Your time has been changed.' : STATUS[booking.status]}</h2>
        <div className="receipt">
          <strong>{booking.serviceName}</strong>
          <span>with {booking.barberName}</span>
          <span>
            {dateParts(booking.startsAt.slice(0, 10)).long}, {clockTime(booking.startsAt)}
          </span>
        </div>
        {!changing && booking.canReschedule && (
          <div className="actions">
            <button type="button" onClick={() => setChanging(true)}>
              Change time
            </button>
          </div>
        )}
      </div>
      {changing && booking.canReschedule ? (
        <Reschedule
          token={token}
          booking={booking}
          onMoved={(next) => {
            setBooking(next)
            setMoved(true)
            setChanging(false)
          }}
          onStale={() => {
            setChanging(false)
            load()
          }}
          onClose={() => setChanging(false)}
        />
      ) : (
        !booking.canReschedule &&
        booking.status === 'CONFIRMED' && (
          <Notice>
            {booking.rescheduled
              ? 'You have already changed this booking once, so it cannot be changed again.'
              : 'It is less than 24 hours before your booking, so it can no longer be changed.'}
          </Notice>
        )
      )}
    </>
  )
}

export default ManagePage
