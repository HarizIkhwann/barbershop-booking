import { useEffect, useState } from 'react'
import { getJson, postJson } from './api'
import { bookableDates, clockTime, dateParts, partsOfDay } from './shopTime'

export type Manage = {
  status: string
  serviceName: string
  barberName: string
  startsAt: string
  rescheduled: boolean
  canReschedule: boolean
}

const PROBLEMS: Record<string, string> = {
  too_late: 'It is now less than 24 hours before your booking, so it can no longer be changed.',
  already_rescheduled: 'This booking has already been changed once.',
  not_confirmed: 'This booking cannot be changed.',
  not_available: 'That time is not available. Pick another.',
}

type Props = {
  token: string
  booking: Manage
  onMoved: (moved: Manage) => void
  onStale: () => void
  onClose: () => void
}

/** Picks another time for the same service and barber. Moving is free, and possible once. */
function Reschedule({ token, booking, onMoved, onStale, onClose }: Props) {
  const [dates] = useState(() => bookableDates())
  const [date, setDate] = useState(dates[0])
  const [result, setResult] = useState<{ date: string; slots?: string[] }>()
  const [attempt, setAttempt] = useState(0)
  const [picked, setPicked] = useState<{ date: string; slot: string }>()
  const [problem, setProblem] = useState<string>()
  const [sending, setSending] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    getJson<{ slots: string[] }>(`/api/manage/${encodeURIComponent(token)}/slots?date=${date}`, controller.signal)
      .then(({ slots }) => setResult({ date, slots }))
      .catch(() => {
        if (!controller.signal.aborted) setResult({ date })
      })
    return () => controller.abort()
  }, [token, date, attempt])

  const current = result && result.date === date ? result : undefined
  const slot = picked && picked.date === date && current?.slots?.includes(picked.slot) ? picked.slot : undefined

  const confirm = async () => {
    if (!slot || sending) return
    setSending(true)
    setProblem(undefined)
    try {
      const reply = await postJson<Manage & { code?: string }>(
        `/api/manage/${encodeURIComponent(token)}/reschedule`,
        { startsAt: slot },
      )
      if (reply.ok && reply.body) return onMoved(reply.body)
      const code = reply.body?.code ?? ''
      if (reply.status === 409) {
        setProblem('Someone just took that time. Pick another.')
        setPicked(undefined)
        setAttempt((n) => n + 1)
      } else if (reply.status === 422 && (code === 'too_late' || code === 'already_rescheduled' || code === 'not_confirmed')) {
        setProblem(PROBLEMS[code])
        onStale()
      } else if (reply.status === 422) {
        setProblem(PROBLEMS.not_available)
        setPicked(undefined)
        setAttempt((n) => n + 1)
      } else if (reply.status === 429) {
        setProblem('Too many requests. Wait a minute, then try again.')
      } else {
        setProblem('We could not change your booking. Try again in a minute.')
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  return (
    <section aria-label="Change your time">
      <h2>Change your time</h2>
      <p>
        {booking.serviceName} with {booking.barberName}. You can change it once, up to 24 hours before.
      </p>
      <fieldset>
        <legend>Day</legend>
        <div className="days">
          {dates.map((value) => {
            const parts = dateParts(value)
            return (
              <label key={value}>
                <input
                  type="radio"
                  name="date"
                  aria-label={parts.long}
                  checked={date === value}
                  onChange={() => setDate(value)}
                />
                <span>{parts.weekday}</span>
                <strong>{parts.day}</strong>
                <span>{parts.month}</span>
              </label>
            )
          })}
        </div>
      </fieldset>

      <section aria-live="polite">
        <h3>Free times on {dateParts(date).long}</h3>
        {!current ? (
          <p>Checking the appointment book…</p>
        ) : !current.slots ? (
          <div role="alert">
            <p>The free times did not load. Check your connection, then try again.</p>
            <button type="button" onClick={() => setAttempt((n) => n + 1)}>
              Try again
            </button>
          </div>
        ) : current.slots.length === 0 ? (
          <p>Nothing free on this day. Try another day.</p>
        ) : (
          partsOfDay(current.slots).map((part) => (
            <div className="part" key={part.name}>
              <h3>{part.name}</h3>
              <ul>
                {part.slots.map((time) => (
                  <li key={time}>
                    <button
                      type="button"
                      aria-pressed={picked?.date === date && picked?.slot === time}
                      onClick={() => setPicked({ date, slot: time })}
                    >
                      {clockTime(time)}
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          ))
        )}
      </section>

      {problem && <p role="alert">{problem}</p>}
      {slot && (
        <p>
          Move to {dateParts(date).long}, {clockTime(slot)}?
        </p>
      )}
      <button type="button" onClick={confirm} disabled={!slot || sending}>
        {sending ? 'Changing…' : 'Change my time'}
      </button>{' '}
      <button type="button" onClick={onClose} disabled={sending}>
        Keep my time
      </button>
    </section>
  )
}

export default Reschedule
