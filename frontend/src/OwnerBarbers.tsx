import { useEffect, useState, type FormEvent } from 'react'
import { ApiError, getJson } from './api'
import type { Preset } from './OwnerBookings'
import { clockTime, dateAndTime } from './shopTime'
import { staffPost, staffPut } from './staffApi'
import { Badge, Field, Loading, Notice } from './ui'

type Span = { start: string; end: string }
type Day = { weekday: number; shifts: Span[] }
type Person = { id: number; displayName: string; email: string; active: boolean; days: Day[] }
type Clash = { id: number; status: string; startsAt: string; serviceName: string; customerName: string }
type Blocked = { barberId: number; name: string; what: string; bookings: Clash[] }

const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']

const clock = (hhmm: string) => clockTime(`2000-01-01T${hhmm}:00+08:00`)

/** "Mon to Sat, 10:00 am to 8:00 pm", or the days one by one when they differ. */
function summary(days: Day[]) {
  const worked = days.filter((day) => day.shifts.length > 0)
  if (worked.length === 0) return 'No hours yet, so no times are offered.'
  const text = (day: Day) => day.shifts.map((s) => `${clock(s.start)} to ${clock(s.end)}`).join(' and ')
  const first = worked[0]
  const sameHours = worked.every((day) => text(day) === text(first))
  const consecutive = worked.every((day, i) => i === 0 || day.weekday === worked[i - 1].weekday + 1)
  if (sameHours && consecutive && worked.length > 1) {
    return `${DAYS[first.weekday - 1].slice(0, 3)} to ${DAYS[worked[worked.length - 1].weekday - 1].slice(0, 3)}, ${text(first)}`
  }
  return worked.map((day) => `${DAYS[day.weekday - 1].slice(0, 3)} ${text(day)}`).join('; ')
}

function refusal(status: number, code?: string) {
  if (code === 'email_taken') return 'That email already has a login. Use a different one.'
  if (code === 'too_many') return 'There are as many barbers as the shop allows. Turn one off instead.'
  if (code === 'demo_login') return 'This is the login the demo shows to everyone, so its email and password stay the same and it stays on.'
  if (code === 'last_active') return 'At least one barber must stay on, so guests can book.'
  if (status === 400)
    return 'Check the details. The name needs 1 to 40 letters, the email must be valid, and a password needs 8 to 72 characters.'
  return 'That did not save. Reload the page, then try again.'
}

function HoursEditor({
  person,
  sending,
  onSave,
  onCancel,
}: {
  person: Person
  sending: boolean
  onSave: (days: Day[]) => void
  onCancel: () => void
}) {
  const [days, setDays] = useState<Day[]>(() =>
    DAYS.map((_, i) => person.days.find((day) => day.weekday === i + 1) ?? { weekday: i + 1, shifts: [] }),
  )

  const setShifts = (weekday: number, shifts: Span[]) =>
    setDays((current) => current.map((day) => (day.weekday === weekday ? { ...day, shifts } : day)))

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    onSave(days)
  }

  return (
    <form className="paper timeoff" onSubmit={submit} aria-label={`Hours for ${person.displayName}`}>
      <h3>Hours for {person.displayName}</h3>
      <p className="cap">Times are in steps of 15 minutes. A day with no shifts is a day off. Up to 3 shifts a day.</p>
      {days.map((day) => (
        <fieldset key={day.weekday} className="shifts">
          <legend>{DAYS[day.weekday - 1]}</legend>
          {day.shifts.length === 0 && <span>Day off </span>}
          {day.shifts.map((shift, index) => (
            <span key={index} className="shift">
              <Field label={`${DAYS[day.weekday - 1]} shift ${index + 1} start`}>
                <input
                  type="time"
                  step={900}
                  required
                  value={shift.start}
                  onChange={(e) => setShifts(day.weekday, day.shifts.map((s, i) => (i === index ? { ...s, start: e.target.value } : s)))}
                />
              </Field>
              <Field label={`${DAYS[day.weekday - 1]} shift ${index + 1} end`}>
                <input
                  type="time"
                  step={900}
                  required
                  value={shift.end}
                  onChange={(e) => setShifts(day.weekday, day.shifts.map((s, i) => (i === index ? { ...s, end: e.target.value } : s)))}
                />
              </Field>
              <button
                type="button"
                className="quiet"
                aria-label={`Remove ${DAYS[day.weekday - 1]} shift ${index + 1}`}
                onClick={() => setShifts(day.weekday, day.shifts.filter((_, i) => i !== index))}
              >
                Remove
              </button>
            </span>
          ))}
          {day.shifts.length < 3 && (
            <button
              type="button"
              className="quiet"
              aria-label={`Add a shift on ${DAYS[day.weekday - 1]}`}
              onClick={() => setShifts(day.weekday, [...day.shifts, { start: '10:00', end: '20:00' }])}
            >
              Add a shift
            </button>
          )}
        </fieldset>
      ))}
      <button type="submit" disabled={sending}>
        {sending ? 'Saving…' : 'Save hours'}
      </button>{' '}
      <button type="button" className="quiet" disabled={sending} onClick={onCancel}>
        Cancel
      </button>
    </form>
  )
}

function EditForm({ person, sending, onSave, onCancel }: { person: Person; sending: boolean; onSave: (v: { displayName: string; email: string; newPassword?: string }) => void; onCancel: () => void }) {
  const [displayName, setDisplayName] = useState(person.displayName)
  const [email, setEmail] = useState(person.email)
  const [newPassword, setNewPassword] = useState('')
  return (
    <form
      className="paper timeoff"
      aria-label={`Edit ${person.displayName}`}
      onSubmit={(event) => {
        event.preventDefault()
        onSave({ displayName, email, newPassword: newPassword || undefined })
      }}
    >
      <h3>Edit {person.displayName}</h3>
      <div className="filters">
        <Field label="Name">
          <input type="text" required maxLength={40} value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
        </Field>
        <Field label="Login email">
          <input type="email" required maxLength={120} value={email} onChange={(e) => setEmail(e.target.value)} />
        </Field>
        <Field label="New password (optional)" hint="Leave empty to keep the current one. 8 to 72 characters.">
          <input type="password" autoComplete="new-password" minLength={8} maxLength={72} value={newPassword} onChange={(e) => setNewPassword(e.target.value)} />
        </Field>
      </div>
      <button type="submit" disabled={sending}>
        {sending ? 'Saving…' : 'Save'}
      </button>{' '}
      <button type="button" className="quiet" disabled={sending} onClick={onCancel}>
        Cancel
      </button>
    </form>
  )
}

/** The barbers, their logins and their weekly hours. Nothing is deleted. */
function BarbersTab({
  onLoggedOut,
  onShowBookings,
  onChanged,
}: {
  onLoggedOut: () => void
  onShowBookings: (filters: Preset) => void
  onChanged: () => void
}) {
  const [list, setList] = useState<Person[]>()
  const [version, setVersion] = useState(0)
  const [problem, setProblem] = useState<string>()
  const [notice, setNotice] = useState<string>()
  const [blocked, setBlocked] = useState<Blocked>()
  const [editing, setEditing] = useState<{ id: number; part: 'details' | 'hours' }>()
  const [sending, setSending] = useState(false)
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')

  // A refusal appears above the long list, so bring it into view.
  useEffect(() => {
    if (blocked || problem) document.querySelector('[role="alert"]')?.scrollIntoView({ block: 'center' })
  }, [blocked, problem])

  useEffect(() => {
    const controller = new AbortController()
    getJson<Person[]>('/api/admin/barbers', controller.signal)
      .then(setList)
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else setProblem('We could not load the barbers. Reload the page.')
      })
    return () => controller.abort()
  }, [version, onLoggedOut])

  async function save(request: () => Promise<Response>, done: string, person?: Person, what = 'make that change') {
    if (sending) return false
    setSending(true)
    setProblem(undefined)
    setNotice(undefined)
    setBlocked(undefined)
    let saved = false
    try {
      const response = await request()
      if (response.status === 401) {
        onLoggedOut()
        return false
      }
      if (response.ok) {
        saved = true
        setNotice(done)
        setEditing(undefined)
        setVersion((n) => n + 1)
        onChanged()
      } else {
        const body = (await response.json().catch(() => ({}))) as { code?: string; bookings?: Clash[] }
        if (body.code === 'bookings_inside' && person) {
          setBlocked({ barberId: person.id, name: person.displayName, what, bookings: body.bookings ?? [] })
        } else {
          setProblem(response.status === 400 && what.startsWith('set') ? 'Check the times. Each shift must end after it starts, shifts on one day cannot overlap, and times are in steps of 15 minutes.' : refusal(response.status, body.code))
        }
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
    return saved
  }

  const put = (person: Person, values: object) =>
    staffPut(`/api/admin/barbers/${person.id}`, { displayName: person.displayName, email: person.email, active: person.active, ...values })

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const name = displayName.trim()
    const saved = await save(
      () => staffPost('/api/admin/barbers', { displayName, email, password }),
      `Added ${name}. Set their hours, or no times are offered.`,
    )
    if (saved) {
      setDisplayName('')
      setEmail('')
      setPassword('')
    }
  }

  return (
    <>
      <h2 className="title">Barbers</h2>
      <form className="paper timeoff" onSubmit={add} aria-label="Add a barber">
        <h3>Add a barber</h3>
        <div className="filters">
          <Field label="Name">
            <input type="text" required maxLength={40} value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
          </Field>
          <Field label="Login email">
            <input type="email" required maxLength={120} value={email} onChange={(e) => setEmail(e.target.value)} />
          </Field>
          <Field label="Password" hint="8 to 72 characters. Tell the barber, as they cannot change it yet.">
            <input type="password" required autoComplete="new-password" minLength={8} maxLength={72} value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
        </div>
        <button type="submit" disabled={sending}>
          {sending ? 'Saving…' : 'Add barber'}
        </button>
      </form>

      {blocked && (
        <Notice tone="error" alert>
          <p>
            {blocked.name} has {blocked.bookings.length === 1 ? '1 booking' : `${blocked.bookings.length} bookings`} that would be left
            outside. Move {blocked.bookings.length === 1 ? 'it' : 'them'} first, then {blocked.what}.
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
            onClick={() =>
              onShowBookings({
                barberId: String(blocked.barberId),
                from: blocked.bookings[0]?.startsAt.slice(0, 10) ?? '',
                to: blocked.bookings[blocked.bookings.length - 1]?.startsAt.slice(0, 10) ?? '',
              })
            }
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

      <h3 className="dayhead">All barbers</h3>
      <p className="cap">Nothing is deleted. A barber who is off is hidden from guests and cannot log in, and their history stays.</p>
      {!list ? (
        !problem && <Loading>Loading barbers…</Loading>
      ) : (
        <ul className="visits">
          {list.map((person) => (
            <li key={person.id} className="visit">
              {editing?.id === person.id && editing.part === 'details' ? (
                <EditForm
                  person={person}
                  sending={sending}
                  onCancel={() => setEditing(undefined)}
                  onSave={(values) => save(() => put(person, values), `Saved ${values.displayName.trim()}.`, person)}
                />
              ) : editing?.id === person.id && editing.part === 'hours' ? (
                <HoursEditor
                  person={person}
                  sending={sending}
                  onCancel={() => setEditing(undefined)}
                  onSave={(days) =>
                    save(
                      () => staffPut(`/api/admin/barbers/${person.id}/hours`, { days }),
                      `Saved ${person.displayName}'s hours.`,
                      person,
                      'set the hours again',
                    )
                  }
                />
              ) : (
                <>
                  <span className="when">{person.displayName}</span>
                  <span className="what">
                    {summary(person.days)}
                    <br />
                    {person.email}
                  </span>
                  <span className="who-line">
                    <Badge tone={person.active ? 'ok' : 'neutral'}>{person.active ? 'On' : 'Off'}</Badge>
                  </span>
                  <span className="actions">
                    <button type="button" className="quiet" aria-label={`Edit ${person.displayName}`} onClick={() => setEditing({ id: person.id, part: 'details' })}>
                      Edit
                    </button>
                    <button type="button" className="quiet" aria-label={`Set hours for ${person.displayName}`} onClick={() => setEditing({ id: person.id, part: 'hours' })}>
                      Set hours
                    </button>
                    <button
                      type="button"
                      className="quiet"
                      disabled={sending}
                      aria-label={`${person.active ? 'Turn off' : 'Turn on'} ${person.displayName}`}
                      onClick={() =>
                        save(
                          () => put(person, { active: !person.active }),
                          person.active ? `${person.displayName} is off. Guests no longer see them.` : `${person.displayName} is on again.`,
                          person,
                          'turn them off again',
                        )
                      }
                    >
                      {person.active ? 'Turn off' : 'Turn on'}
                    </button>
                  </span>
                </>
              )}
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

export default BarbersTab
