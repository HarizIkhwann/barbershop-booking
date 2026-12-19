import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { ApiError, getJson } from './api'
import { clockTime, dateParts } from './shopTime'
import { staffPost } from './staffApi'
import OwnerView from './OwnerView'
import { Badge, Field, Loading, Notice } from './ui'

type Outcome = 'COMPLETED' | 'NO_SHOW'

type Visit = {
  id: number
  status: 'CONFIRMED' | Outcome
  startsAt: string
  serviceName: string
  customerName: string
  phone: string
  email: string | null
  actions: Outcome[]
}

type Day = { date: string; today: string; bookings: Visit[] }

const STATUS_NAME = { CONFIRMED: 'Booked', COMPLETED: 'Completed', NO_SHOW: 'No-show' }
const ACTION_NAME = { COMPLETED: 'Completed', NO_SHOW: 'No-show' }

const PROBLEMS: Record<string, string> = {
  not_started: 'That booking has not started yet.',
  final: 'It is too late to change that one.',
  not_confirmed: 'That booking is no longer open.',
}

/** The barber's page: log in, see a day's bookings, and close them. */
function StaffPage() {
  const [me, setMe] = useState<Me | null>()
  const [failed, setFailed] = useState(false)

  const load = useCallback(() => {
    getJson<Me>('/api/staff/me')
      .then(setMe)
      .catch((error) => {
        if (error instanceof ApiError && error.status === 401) setMe(null)
        else setFailed(true)
      })
  }, [])

  useEffect(load, [load])

  const loggedOut = useCallback(() => setMe(null), [])

  if (failed) return <Notice tone="error" alert>We could not reach the shop. Reload the page.</Notice>
  if (me === undefined) return <Loading>Loading…</Loading>
  if (me === null) return <Login onLogin={load} />
  if (me.role === 'owner') return <OwnerView name={me.name} onLoggedOut={loggedOut} />
  return <DayView name={me.name} onLoggedOut={loggedOut} />
}

type Me = { name: string; role: 'barber' | 'owner' }

function Login({ onLogin }: { onLogin: () => void }) {
  const [demo, setDemo] = useState<{ email: string; password: string; ownerEmail?: string }>()
  const [sending, setSending] = useState(false)
  const [problem, setProblem] = useState<string>()

  useEffect(() => {
    fetch('/api/staff/demo')
      .then(async (response) => {
        if (response.status === 200) setDemo(await response.json())
      })
      .catch(() => {})
  }, [])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    setSending(true)
    setProblem(undefined)
    try {
      const response = await staffPost(
        '/api/staff/login',
        new URLSearchParams({ email: String(fields.get('email')), password: String(fields.get('password')) }),
      )
      if (response.ok) return onLogin()
      setProblem(
        response.status === 429
          ? 'Too many attempts. Try again in 10 minutes.'
          : response.status === 401
            ? 'Wrong email or password.'
            : 'We could not log you in. Reload the page, then try again.',
      )
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  return (
    <form className="paper login" onSubmit={submit}>
      <h2>Staff login</h2>
      {demo && (
        <Notice>
          This is a demo. Log in as the barber <code>{demo.email}</code>
          {demo.ownerEmail && (
            <>
              {' '}
              or the owner <code>{demo.ownerEmail}</code>
            </>
          )}{' '}
          with the password <code>{demo.password}</code>.
        </Notice>
      )}
      <Field label="Email">
        <input name="email" type="email" autoComplete="username" required />
      </Field>
      <Field label="Password">
        <input name="password" type="password" autoComplete="current-password" required />
      </Field>
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      <button type="submit" className="block" disabled={sending}>
        {sending ? 'Logging in…' : 'Log in'}
      </button>
    </form>
  )
}

function addDays(date: string, days: number) {
  const day = new Date(`${date}T00:00:00Z`)
  day.setUTCDate(day.getUTCDate() + days)
  return day.toISOString().slice(0, 10)
}

function DayView({ name, onLoggedOut }: { name: string; onLoggedOut: () => void }) {
  const [date, setDate] = useState<string>()
  const [day, setDay] = useState<Day>()
  const [problem, setProblem] = useState<string>()
  const [saving, setSaving] = useState(false)
  const [version, setVersion] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    getJson<Day>(`/api/staff/bookings${date ? `?date=${date}` : ''}`, controller.signal)
      .then(setDay)
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else setProblem('We could not load the bookings. Reload the page.')
      })
    return () => controller.abort()
  }, [date, version, onLoggedOut])

  function show(next: string) {
    setProblem(undefined)
    setDay(undefined)
    setDate(next)
  }

  async function close(visit: Visit, status: Outcome) {
    setSaving(true)
    setProblem(undefined)
    try {
      const response = await staffPost(`/api/staff/bookings/${visit.id}/close`, { status })
      if (response.status === 401) return onLoggedOut()
      if (!response.ok) {
        const { code } = (await response.json().catch(() => ({}))) as { code?: string }
        setProblem(PROBLEMS[code ?? ''] ?? 'That did not save. Reload the page, then try again.')
      }
      setVersion((current) => current + 1)
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    } finally {
      setSaving(false)
    }
  }

  async function logOut() {
    try {
      const response = await staffPost('/api/staff/logout')
      if (response.ok || response.status === 401) return onLoggedOut()
    } catch {
      // Falls through to the message.
    }
    setProblem('We could not log you out. Try again.')
  }

  return (
    <>
      <div className="who">
        <p>
          Signed in as <strong>{name}</strong>
        </p>
        <button type="button" className="quiet" onClick={logOut}>
          Log out
        </button>
      </div>
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {!day ? (
        !problem && <Loading>Loading bookings…</Loading>
      ) : (
        <>
          <div className="daybar">
            <h2 className="title">
              {day.date === day.today ? 'Today, ' : ''}
              {dateParts(day.date).long}
            </h2>
            <button type="button" className="quiet" onClick={() => show(addDays(day.date, -1))}>
              Previous day
            </button>
            {day.date !== day.today && (
              <button type="button" className="quiet" onClick={() => show(day.today)}>
                Today
              </button>
            )}
            <button type="button" className="quiet" onClick={() => show(addDays(day.date, 1))}>
              Next day
            </button>
            <input
              type="date"
              aria-label="Go to a date"
              value={day.date}
              onChange={(event) => event.target.value && show(event.target.value)}
            />
          </div>
          {day.bookings.length === 0 && <Notice>No bookings on this day.</Notice>}
          <ul className="visits">
            {day.bookings.map((visit) => (
              <li key={visit.id} className={`visit ${visit.status}`}>
                <span className="when">{clockTime(visit.startsAt)}</span>
                <span className="what">
                  <strong>{visit.serviceName}</strong>
                  <Badge tone={visit.status === 'CONFIRMED' ? 'ok' : visit.status === 'NO_SHOW' ? 'bad' : 'neutral'}>
                    {STATUS_NAME[visit.status]}
                  </Badge>
                </span>
                <span className="who-line">
                  {visit.customerName} · {visit.phone}
                  {visit.email && ` · ${visit.email}`}
                </span>
                {visit.actions.length > 0 && (
                  <span className="actions">
                    {visit.actions.map((action) => (
                      <button
                        key={action}
                        type="button"
                        className={action === 'COMPLETED' ? undefined : 'quiet'}
                        disabled={saving}
                        onClick={() => close(visit, action)}
                      >
                        Mark {ACTION_NAME[action].toLowerCase()}
                      </button>
                    ))}
                  </span>
                )}
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  )
}

export default StaffPage
