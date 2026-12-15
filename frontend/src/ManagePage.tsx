import { useCallback, useEffect, useState } from 'react'
import { ApiError, getJson } from './api'
import Reschedule, { type Manage } from './Reschedule'
import { clockTime, dateParts } from './shopTime'
import { STATUS } from './status'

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

  if (failed) return <p role="alert">{failed}</p>
  if (!booking) return <p role="status">Looking up your booking…</p>

  return (
    <>
      <div role="status">
        <h2>{moved ? 'Your time has been changed.' : STATUS[booking.status]}</h2>
        <p>
          {booking.serviceName} with {booking.barberName}
        </p>
        <p>
          {dateParts(booking.startsAt.slice(0, 10)).long}, {clockTime(booking.startsAt)}
        </p>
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
      ) : booking.canReschedule ? (
        <button type="button" onClick={() => setChanging(true)}>
          Change time
        </button>
      ) : (
        booking.status === 'CONFIRMED' && (
          <p>
            {booking.rescheduled
              ? 'You have already changed this booking once, so it cannot be changed again.'
              : 'It is less than 24 hours before your booking, so it can no longer be changed.'}
          </p>
        )
      )}
    </>
  )
}

export default ManagePage
