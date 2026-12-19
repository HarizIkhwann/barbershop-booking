import { useEffect, useState, type FormEvent } from 'react'
import { ApiError, getJson } from './api'
import type { Barber, Preset } from './OwnerBookings'
import { addDays, bookableDates, clockTime, dateAndTime, dateParts } from './shopTime'
import { staffDelete, staffPost } from './staffApi'
import { Field, Loading, Notice } from './ui'

type TimeOff = {
  id: number
  barberId: number
  barberName: string
  startsAt: string
  endsAt: string
  allDay: boolean
  reason: string | null
}

type Clash = { id: number; status: string; startsAt: string; serviceName: string; customerName: string }

type Blocked = { barberId: number; barberName: string; from: string; to: string; bookings: Clash[] }

function when(entry: TimeOff) {
  const first = entry.startsAt.slice(0, 10)
  if (!entry.allDay) return `${dateParts(first).long}, ${clockTime(entry.startsAt)} to ${clockTime(entry.endsAt)}`
  const last = addDays(entry.endsAt.slice(0, 10), -1)
  return last === first
    ? `${dateParts(first).long}, all day`
    : `${dateParts(first).long} to ${dateParts(last).long}, all day`
}

/** Days and hours a barber is away. Times in them cannot be booked or moved to. */
function TimeOffTab({
  barbers,
  onLoggedOut,
  onShowBookings,
}: {
  barbers: Barber[]
  onLoggedOut: () => void
  onShowBookings: (filters: Preset) => void
}) {
  const [list, setList] = useState<TimeOff[]>()
  const [version, setVersion] = useState(0)
  const [problem, setProblem] = useState<string>()
  const [notice, setNotice] = useState<string>()
  const [removing, setRemoving] = useState<number>()
  const [blocked, setBlocked] = useState<Blocked>()
  const [sending, setSending] = useState(false)
  const [today] = useState(() => bookableDates()[0])
  const [barberId, setBarberId] = useState('')
  const [fromDate, setFromDate] = useState(today)
  const [toDate, setToDate] = useState(today)
  const [hours, setHours] = useState(false)
  const [startTime, setStartTime] = useState('10:00')
  const [endTime, setEndTime] = useState('20:00')
  const [reason, setReason] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    getJson<TimeOff[]>('/api/admin/time-off', controller.signal)
      .then(setList)
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else setProblem('We could not load the time off. Reload the page.')
      })
    return () => controller.abort()
  }, [version, onLoggedOut])

  const chosen = barberId || String(barbers[0]?.id ?? '')
  const chosenName = barbers.find((barber) => String(barber.id) === chosen)?.displayName ?? ''

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (sending || !chosen) return
    setSending(true)
    setProblem(undefined)
    setNotice(undefined)
    setBlocked(undefined)
    const last = hours ? fromDate : toDate
    try {
      const response = await staffPost('/api/admin/time-off', {
        barberId: Number(chosen),
        fromDate,
        toDate: last,
        ...(hours ? { startTime, endTime } : {}),
        reason: reason.trim() || undefined,
      })
      if (response.status === 401) return onLoggedOut()
      if (response.ok) {
        setNotice(`Added time off for ${chosenName}.`)
        setReason('')
        setVersion((n) => n + 1)
      } else {
        const body = (await response.json().catch(() => ({}))) as { code?: string; bookings?: Clash[] }
        if (body.code === 'bookings_inside') {
          setBlocked({ barberId: Number(chosen), barberName: chosenName, from: fromDate, to: last, bookings: body.bookings ?? [] })
        } else if (body.code === 'time_off_overlaps') {
          setProblem(`${chosenName} already has time off then. Remove it first, or choose other times.`)
        } else if (body.code === 'too_many') {
          setProblem('There is too much upcoming time off. Remove some first.')
        } else if (response.status === 400) {
          setProblem(
            'Check the times. The last day cannot be before the first, hours need an end after the start, it cannot be over, and 92 days is the longest.',
          )
        } else {
          setProblem('That did not save. Reload the page, then try again.')
        }
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  async function remove(entry: TimeOff) {
    setSending(true)
    setProblem(undefined)
    setNotice(undefined)
    try {
      const response = await staffDelete(`/api/admin/time-off/${entry.id}`)
      if (response.status === 401) return onLoggedOut()
      if (response.ok || response.status === 404) {
        setNotice(`Removed time off for ${entry.barberName}. Those times can be booked again.`)
        setRemoving(undefined)
        setVersion((n) => n + 1)
      } else {
        setProblem('That did not save. Reload the page, then try again.')
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  return (
    <>
      <h2 className="title">Time off</h2>
      <form className="paper timeoff" onSubmit={add} aria-label="Add time off">
        <h3>Add time off</h3>
        <div className="filters">
          <Field label="Barber">
            <select value={chosen} onChange={(e) => setBarberId(e.target.value)}>
              {barbers.map((barber) => (
                <option key={barber.id} value={barber.id}>
                  {barber.displayName}
                </option>
              ))}
            </select>
          </Field>
          <Field label={hours ? 'Day' : 'From'}>
            <input type="date" required value={fromDate} min={today} onChange={(e) => {
              setFromDate(e.target.value)
              if (toDate < e.target.value) setToDate(e.target.value)
            }} />
          </Field>
          {!hours && (
            <Field label="To (last day off)">
              <input type="date" required value={toDate} min={fromDate} onChange={(e) => setToDate(e.target.value)} />
            </Field>
          )}
          <Field label="Length">
            <select value={hours ? 'hours' : 'days'} onChange={(e) => setHours(e.target.value === 'hours')}>
              <option value="days">Whole days</option>
              <option value="hours">Set hours on one day</option>
            </select>
          </Field>
          {hours && (
            <>
              <Field label="From time">
                <input type="time" required value={startTime} onChange={(e) => setStartTime(e.target.value)} />
              </Field>
              <Field label="Until">
                <input type="time" required value={endTime} onChange={(e) => setEndTime(e.target.value)} />
              </Field>
            </>
          )}
          <Field label="Reason (optional)">
            <input type="text" maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} />
          </Field>
        </div>
        <button type="submit" disabled={sending || !chosen}>
          {sending ? 'Saving…' : 'Add time off'}
        </button>
      </form>

      {blocked && (
        <Notice tone="error" alert>
          <p>
            {blocked.barberName} has {blocked.bookings.length === 1 ? '1 booking' : `${blocked.bookings.length} bookings`} in
            that time. Move {blocked.bookings.length === 1 ? 'it' : 'them'} first, then add the time off.
          </p>
          <ul className="clashes">
            {blocked.bookings.map((booking) => (
              <li key={booking.id}>
                {dateAndTime(booking.startsAt)}: {booking.serviceName}, {booking.customerName}
                {booking.status === 'PENDING_PAYMENT' && ' (awaiting deposit)'}
              </li>
            ))}
          </ul>
          <button
            type="button"
            onClick={() => onShowBookings({ barberId: String(blocked.barberId), from: blocked.from, to: blocked.to })}
          >
            Show in Bookings
          </button>
        </Notice>
      )}
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {notice && <Notice tone="success">{notice}</Notice>}

      <h3 className="dayhead">Coming up</h3>
      {!list ? (
        !problem && <Loading>Loading time off…</Loading>
      ) : list.length === 0 ? (
        <Notice>No time off is planned.</Notice>
      ) : (
        <ul className="visits">
          {list.map((entry) => (
            <li key={entry.id} className="visit">
              <span className="when">{entry.barberName}</span>
              <span className="what">
                <strong>{when(entry)}</strong>
              </span>
              {entry.reason && <span className="who-line">{entry.reason}</span>}
              <span className="actions">
                {removing === entry.id ? (
                  <>
                    <span role="group" aria-label={`Remove ${entry.barberName}'s time off`}>
                      Remove this time off?{' '}
                    </span>
                    <button type="button" className="quiet" disabled={sending} onClick={() => setRemoving(undefined)}>
                      Keep
                    </button>
                    <button type="button" disabled={sending} onClick={() => remove(entry)}>
                      Remove
                    </button>
                  </>
                ) : (
                  <button
                    type="button"
                    className="quiet"
                    aria-label={`Remove ${entry.barberName}'s time off, ${when(entry)}`}
                    onClick={() => {
                      setNotice(undefined)
                      setRemoving(entry.id)
                    }}
                  >
                    Remove
                  </button>
                )}
              </span>
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

export default TimeOffTab
