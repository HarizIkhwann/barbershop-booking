import { useCallback, useEffect, useState } from 'react'
import { ApiError, getJson } from './api'
import { DayPicker, TimeGrid } from './pickers'
import { bookableDates, clockTime, dateParts, money } from './shopTime'
import { staffPost } from './staffApi'
import { Badge, Field, Loading, Notice } from './ui'

type Status = 'PENDING_PAYMENT' | 'CONFIRMED' | 'COMPLETED' | 'NO_SHOW' | 'EXPIRED'

type Booking = {
  id: number
  status: Status
  startsAt: string
  endsAt: string
  serviceName: string
  barberId: number
  barberName: string
  customerName: string
  phone: string
  email: string | null
  priceSen: number
  depositSen: number
}

type Listing = { from: string; to: string; truncated: boolean; bookings: Booking[] }
type Barber = { id: number; displayName: string }

const STATUS_NAME: Record<Status, string> = {
  PENDING_PAYMENT: 'Awaiting deposit',
  CONFIRMED: 'Booked',
  COMPLETED: 'Completed',
  NO_SHOW: 'No-show',
  EXPIRED: 'Expired',
}

const TONE: Record<Status, 'ok' | 'neutral' | 'bad' | 'warn'> = {
  PENDING_PAYMENT: 'warn',
  CONFIRMED: 'ok',
  COMPLETED: 'neutral',
  NO_SHOW: 'bad',
  EXPIRED: 'neutral',
}

/** The owner's page: every barber's bookings, and moving one to another time or barber. */
function OwnerView({ name, onLoggedOut }: { name: string; onLoggedOut: () => void }) {
  const [from, setFrom] = useState<string>()
  const [to, setTo] = useState<string>()
  const [barberId, setBarberId] = useState('')
  const [status, setStatus] = useState('')
  const [barbers, setBarbers] = useState<Barber[]>([])
  const [listing, setListing] = useState<Listing>()
  const [problem, setProblem] = useState<string>()
  const [version, setVersion] = useState(0)
  const [moving, setMoving] = useState<number>()
  const [notice, setNotice] = useState<string>()

  useEffect(() => {
    getJson<Barber[]>('/api/barbers').then(setBarbers).catch(() => {})
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    const query = new URLSearchParams()
    if (from) query.set('from', from)
    if (to) query.set('to', to)
    if (barberId) query.set('barberId', barberId)
    if (status) query.set('status', status)
    getJson<Listing>(`/api/admin/bookings?${query}`, controller.signal)
      .then((found) => {
        setListing(found)
        setProblem(undefined)
      })
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else if (error instanceof ApiError && error.status === 400) setProblem('Choose dates in order, no more than 92 days apart.')
        else setProblem('We could not load the bookings. Reload the page.')
      })
    return () => controller.abort()
  }, [from, to, barberId, status, version, onLoggedOut])

  async function logOut() {
    try {
      const response = await staffPost('/api/staff/logout')
      if (response.ok || response.status === 401) return onLoggedOut()
    } catch {
      // Falls through to the message.
    }
    setProblem('We could not log you out. Try again.')
  }

  const moved = useCallback((message: string) => {
    setMoving(undefined)
    setNotice(message)
    setVersion((n) => n + 1)
  }, [])

  const days = listing ? groupByDay(listing.bookings) : []

  return (
    <>
      <div className="who">
        <p>
          Signed in as <strong>{name}</strong>, owner
        </p>
        <button type="button" className="quiet" onClick={logOut}>
          Log out
        </button>
      </div>
      <h2 className="title">Bookings</h2>

      <form className="filters" onSubmit={(event) => event.preventDefault()} aria-label="Filter bookings">
        <Field label="From">
          <input type="date" value={from ?? listing?.from ?? ''} onChange={(e) => e.target.value && setFrom(e.target.value)} />
        </Field>
        <Field label="To">
          <input type="date" value={to ?? listing?.to ?? ''} onChange={(e) => e.target.value && setTo(e.target.value)} />
        </Field>
        <Field label="Barber">
          <select value={barberId} onChange={(e) => setBarberId(e.target.value)}>
            <option value="">All barbers</option>
            {barbers.map((barber) => (
              <option key={barber.id} value={barber.id}>
                {barber.displayName}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Status">
          <select value={status} onChange={(e) => setStatus(e.target.value)}>
            <option value="">Booked or unpaid</option>
            <option value="COMPLETED">Completed</option>
            <option value="NO_SHOW">No-show</option>
            <option value="EXPIRED">Expired</option>
          </select>
        </Field>
      </form>

      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {notice && <Notice tone="success">{notice}</Notice>}
      {!listing ? (
        !problem && <Loading>Loading bookings…</Loading>
      ) : (
        <>
          {listing.bookings.length === 0 && <Notice>No bookings match. Change the dates or filters.</Notice>}
          {days.map(([date, bookings]) => (
            <section key={date} aria-label={dateParts(date).long}>
              <h3 className="dayhead">{dateParts(date).long}</h3>
              <ul className="visits">
                {bookings.map((booking) => (
                  <li key={booking.id} className={`visit ${booking.status}${moving === booking.id ? ' moving' : ''}`}>
                    <span className="when">{clockTime(booking.startsAt)}</span>
                    <span className="what">
                      <strong>
                        {booking.serviceName} with {booking.barberName}
                      </strong>
                      <Badge tone={TONE[booking.status]}>{STATUS_NAME[booking.status]}</Badge>
                    </span>
                    <span className="who-line">
                      {booking.customerName} · {booking.phone}
                      {booking.email && ` · ${booking.email}`} · {money(booking.priceSen)}, deposit{' '}
                      {money(booking.depositSen)}
                    </span>
                    {booking.status === 'CONFIRMED' && moving !== booking.id && (
                      <span className="actions">
                        <button
                          type="button"
                          className="quiet"
                          onClick={() => {
                            setNotice(undefined)
                            setMoving(booking.id)
                          }}
                          aria-label={`Move ${booking.customerName}, ${dateParts(date).long} at ${clockTime(booking.startsAt)}`}
                        >
                          Move
                        </button>
                      </span>
                    )}
                    {moving === booking.id && (
                      <MovePanel
                        booking={booking}
                        barbers={barbers}
                        onClose={() => setMoving(undefined)}
                        onMoved={moved}
                        onStale={() => {
                          setMoving(undefined)
                          setVersion((n) => n + 1)
                        }}
                        onLoggedOut={onLoggedOut}
                      />
                    )}
                  </li>
                ))}
              </ul>
            </section>
          ))}
          {listing.truncated && (
            <p className="cap">Showing the first 200 bookings. Narrow the dates or pick a barber to see the rest.</p>
          )}
        </>
      )}
    </>
  )
}

function groupByDay(bookings: Booking[]): [string, Booking[]][] {
  const days = new Map<string, Booking[]>()
  for (const booking of bookings) {
    const date = booking.startsAt.slice(0, 10)
    days.set(date, [...(days.get(date) ?? []), booking])
  }
  return [...days.entries()]
}

const PROBLEMS: Record<string, string> = {
  not_confirmed: 'That booking is no longer open, so it cannot be moved.',
  already_started: 'That booking has already started, so it cannot be moved.',
  not_available: 'That time is not available. Pick another.',
}

type MoveProps = {
  booking: Booking
  barbers: Barber[]
  onClose: () => void
  onMoved: (message: string) => void
  onStale: () => void
  onLoggedOut: () => void
}

/** Picks another barber and time for one booking. The customer's own link keeps working. */
function MovePanel({ booking, barbers, onClose, onMoved, onStale, onLoggedOut }: MoveProps) {
  const [dates] = useState(() => bookableDates())
  const [barberId, setBarberId] = useState(booking.barberId)
  const [date, setDate] = useState(() => (dates.includes(booking.startsAt.slice(0, 10)) ? booking.startsAt.slice(0, 10) : dates[0]))
  const [result, setResult] = useState<{ key: string; slots?: string[] }>()
  const [attempt, setAttempt] = useState(0)
  const [picked, setPicked] = useState<string>()
  const [problem, setProblem] = useState<string>()
  const [sending, setSending] = useState(false)

  const key = `${barberId}|${date}`
  useEffect(() => {
    const controller = new AbortController()
    getJson<{ slots: string[] }>(`/api/admin/bookings/${booking.id}/slots?date=${date}&barberId=${barberId}`, controller.signal)
      .then(({ slots }) => setResult({ key, slots }))
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else if (error instanceof ApiError && error.status === 422) onStale()
        else setResult({ key })
      })
    return () => controller.abort()
  }, [booking.id, barberId, date, attempt, key, onLoggedOut, onStale])

  const current = result?.key === key ? result : undefined
  const slot = picked && current?.slots?.includes(picked) ? picked : undefined
  const barberName = barbers.find((barber) => barber.id === barberId)?.displayName ?? booking.barberName

  async function confirm() {
    if (!slot || sending) return
    setSending(true)
    setProblem(undefined)
    try {
      const response = await staffPost(`/api/admin/bookings/${booking.id}/move`, { startsAt: slot, barberId })
      if (response.status === 401) return onLoggedOut()
      if (response.ok) return onMoved(`Moved ${booking.customerName} to ${dateParts(date).long}, ${clockTime(slot)} with ${barberName}.`)
      const { code } = (await response.json().catch(() => ({}))) as { code?: string }
      if (response.status === 409) {
        setProblem('Someone just took that time. Pick another.')
        setPicked(undefined)
        setAttempt((n) => n + 1)
      } else if (code === 'not_confirmed' || code === 'already_started') {
        onStale()
        return
      } else if (response.status === 422) {
        setProblem(PROBLEMS.not_available)
        setPicked(undefined)
        setAttempt((n) => n + 1)
      } else {
        setProblem('That did not save. Reload the page, then try again.')
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  return (
    <section className="move" aria-label={`Move ${booking.customerName}`}>
      <h3>Move {booking.customerName}</h3>
      <Field label="Barber">
        <select value={barberId} onChange={(e) => setBarberId(Number(e.target.value))}>
          {barbers.map((barber) => (
            <option key={barber.id} value={barber.id}>
              {barber.displayName}
            </option>
          ))}
        </select>
      </Field>
      <DayPicker dates={dates} value={date} onChange={setDate} />
      <section aria-live="polite">
        <h3>Free times on {dateParts(date).long}</h3>
        {!current ? (
          <Loading>Checking the appointment book…</Loading>
        ) : !current.slots ? (
          <Notice tone="error" alert>
            <p>The free times did not load. Check your connection, then try again.</p>
            <button type="button" onClick={() => setAttempt((n) => n + 1)}>
              Try again
            </button>
          </Notice>
        ) : current.slots.length === 0 ? (
          <p className="muted">Nothing free for {barberName} on this day. Try another day or barber.</p>
        ) : (
          <TimeGrid slots={current.slots} picked={slot} onPick={setPicked} />
        )}
      </section>
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {slot && (
        <Notice>
          Move to {dateParts(date).long}, {clockTime(slot)} with {barberName}?
        </Notice>
      )}
      <div className="actions">
        <button type="button" className="quiet" onClick={onClose} disabled={sending}>
          Keep it as it is
        </button>
        <button type="button" className="grow" onClick={confirm} disabled={!slot || sending}>
          {sending ? 'Moving…' : 'Move booking'}
        </button>
      </div>
    </section>
  )
}

export default OwnerView
