import { useEffect, useState, type FormEvent } from 'react'
import { ApiError, getJson } from './api'
import { money } from './shopTime'
import { staffPost, staffPut } from './staffApi'
import { Badge, Field, Loading, Notice } from './ui'

type Service = { id: number; name: string; durationMin: number; priceSen: number; active: boolean }

const LENGTHS = Array.from({ length: 16 }, (_, i) => (i + 1) * 15)

const toSen = (rm: string) => Math.round(Number(rm) * 100)

/** Why a save was refused, in words the owner can act on. */
function refusal(status: number, code?: string) {
  if (code === 'name_taken') return 'Another service already has that name. Use a different name.'
  if (code === 'too_many') return 'There are as many services as the shop allows. Turn off or rename one instead.'
  if (code === 'last_active') return 'At least one service must stay on, so guests can book.'
  if (status === 400) return 'Check the details. The name needs 1 to 60 letters, and the price must be RM10 to RM1,000.'
  return 'That did not save. Reload the page, then try again.'
}

function ServiceForm({
  service,
  sending,
  label,
  onSave,
  onCancel,
}: {
  service?: Service
  sending: boolean
  label: string
  onSave: (values: { name: string; durationMin: number; priceSen: number }) => void
  onCancel?: () => void
}) {
  const [name, setName] = useState(service?.name ?? '')
  const [durationMin, setDurationMin] = useState(String(service?.durationMin ?? 30))
  const [price, setPrice] = useState(service ? String(service.priceSen / 100) : '')

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    onSave({ name, durationMin: Number(durationMin), priceSen: toSen(price) })
  }

  return (
    <form className="paper timeoff" onSubmit={submit} aria-label={label}>
      <h3>{label}</h3>
      <div className="filters">
        <Field label="Name">
          <input type="text" required maxLength={60} value={name} onChange={(e) => setName(e.target.value)} />
        </Field>
        <Field label="Length">
          <select value={durationMin} onChange={(e) => setDurationMin(e.target.value)}>
            {LENGTHS.map((minutes) => (
              <option key={minutes} value={minutes}>
                {minutes} minutes
              </option>
            ))}
          </select>
        </Field>
        <Field label="Price (RM)" hint="RM10 to RM1,000. The RM10 deposit comes out of it.">
          <input type="number" required min={10} max={1000} step="0.01" inputMode="decimal" value={price} onChange={(e) => setPrice(e.target.value)} />
        </Field>
      </div>
      <button type="submit" disabled={sending}>
        {sending ? 'Saving…' : service ? 'Save' : 'Add service'}
      </button>{' '}
      {onCancel && (
        <button type="button" className="quiet" disabled={sending} onClick={onCancel}>
          Cancel
        </button>
      )}
    </form>
  )
}

/** The services guests can book. Nothing is deleted: a service that is off keeps its old bookings. */
function ServicesTab({ onLoggedOut }: { onLoggedOut: () => void }) {
  const [list, setList] = useState<Service[]>()
  const [version, setVersion] = useState(0)
  const [problem, setProblem] = useState<string>()
  const [notice, setNotice] = useState<string>()
  const [editing, setEditing] = useState<number>()
  const [sending, setSending] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    getJson<Service[]>('/api/admin/services', controller.signal)
      .then(setList)
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else setProblem('We could not load the services. Reload the page.')
      })
    return () => controller.abort()
  }, [version, onLoggedOut])

  async function save(request: () => Promise<Response>, done: string) {
    if (sending) return
    setSending(true)
    setProblem(undefined)
    setNotice(undefined)
    try {
      const response = await request()
      if (response.status === 401) return onLoggedOut()
      if (response.ok) {
        setNotice(done)
        setEditing(undefined)
        setVersion((n) => n + 1)
      } else {
        const body = (await response.json().catch(() => ({}))) as { code?: string }
        setProblem(refusal(response.status, body.code))
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  const change = (service: Service, values: Partial<Service>) =>
    staffPut(`/api/admin/services/${service.id}`, {
      name: service.name,
      durationMin: service.durationMin,
      priceSen: service.priceSen,
      active: service.active,
      ...values,
    })

  return (
    <>
      <h2 className="title">Services</h2>
      <ServiceForm
        key={version}
        label="Add a service"
        sending={sending}
        onSave={(values) => save(() => staffPost('/api/admin/services', values), `Added ${values.name.trim()}.`)}
      />
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {notice && <Notice tone="success">{notice}</Notice>}

      <h3 className="dayhead">All services</h3>
      <p className="cap">Nothing is deleted. A service that is off is hidden from the booking page, and bookings already made for it still work.</p>
      {!list ? (
        !problem && <Loading>Loading services…</Loading>
      ) : (
        <ul className="visits">
          {list.map((service) =>
            editing === service.id ? (
              <li key={service.id} className="visit">
                <ServiceForm
                  service={service}
                  label={`Edit ${service.name}`}
                  sending={sending}
                  onCancel={() => setEditing(undefined)}
                  onSave={(values) => save(() => change(service, values), `Saved ${values.name.trim()}.`)}
                />
              </li>
            ) : (
              <li key={service.id} className="visit">
                <span className="when">{service.durationMin} min</span>
                <span className="what">
                  <strong>{service.name}</strong>
                  <span>{money(service.priceSen)}</span>
                </span>
                <span className="who-line">
                  <Badge tone={service.active ? 'ok' : 'neutral'}>{service.active ? 'On' : 'Off'}</Badge>
                </span>
                <span className="actions">
                  <button type="button" className="quiet" aria-label={`Edit ${service.name}`} onClick={() => setEditing(service.id)}>
                    Edit
                  </button>
                  <button
                    type="button"
                    className="quiet"
                    disabled={sending}
                    aria-label={`${service.active ? 'Turn off' : 'Turn on'} ${service.name}`}
                    onClick={() =>
                      save(
                        () => change(service, { active: !service.active }),
                        service.active ? `${service.name} is off. Guests no longer see it.` : `${service.name} is on. Guests can book it.`,
                      )
                    }
                  >
                    {service.active ? 'Turn off' : 'Turn on'}
                  </button>
                </span>
              </li>
            ),
          )}
        </ul>
      )}
    </>
  )
}

export default ServicesTab
