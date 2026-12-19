import { useEffect, useRef, useState } from 'react'
import { getJson, type Barber, type Service } from './api'
import DetailsForm from './DetailsForm'
import { DayPicker, TimeGrid } from './pickers'
import { bookableDates, clockTime, dateParts, money } from './shopTime'
import { Loading, Notice, Steps } from './ui'

type Catalog = { services: Service[]; barbers: Barber[] }
type Result = { query: string; slots?: string[] }

const STEPS = ['Service', 'Time', 'Details', 'Pay']

function BookingPage() {
  const [dates] = useState(() => bookableDates())
  const [catalog, setCatalog] = useState<Catalog>()
  const [catalogFailed, setCatalogFailed] = useState(false)
  const [step, setStep] = useState(0)
  const [serviceId, setServiceId] = useState<number>()
  const [barberId, setBarberId] = useState<number>()
  const [date, setDate] = useState(dates[0])
  const [result, setResult] = useState<Result>()
  const [attempt, setAttempt] = useState(0)
  // The chosen time, remembered with the choices it was made under.
  const [picked, setPicked] = useState<{ query: string; slot: string }>()
  const [taken, setTaken] = useState<string>()
  const heading = useRef<HTMLHeadingElement>(null)

  useEffect(() => {
    const controller = new AbortController()
    Promise.all([
      getJson<Service[]>('/api/services', controller.signal),
      getJson<Barber[]>('/api/barbers', controller.signal),
    ])
      .then(([services, barbers]) => {
        setCatalog({ services, barbers })
        // A reload must not undo the visitor's choice.
        setServiceId((chosen) => chosen ?? services[0]?.id)
        setCatalogFailed(false)
      })
      .catch(() => {
        if (!controller.signal.aborted) setCatalogFailed(true)
      })
    return () => controller.abort()
  }, [attempt])

  const params = new URLSearchParams({ serviceId: String(serviceId), date })
  if (barberId !== undefined) params.set('barberId', String(barberId))
  const query = serviceId === undefined ? undefined : `/api/availability?${params}`

  useEffect(() => {
    if (!query) return
    const controller = new AbortController()
    getJson<{ slots: string[] }>(query, controller.signal)
      .then(({ slots }) => setResult({ query, slots }))
      .catch(() => {
        if (!controller.signal.aborted) setResult({ query })
      })
    return () => controller.abort()
  }, [query, attempt])

  // Moving to another step moves the screen reader to its heading.
  useEffect(() => {
    if (step > 0) heading.current?.focus()
  }, [step])

  const retry = () => {
    setResult(undefined)
    setCatalogFailed(false)
    setAttempt((n) => n + 1)
  }

  // An answer to an earlier choice is never shown for the current one.
  const current = result && result.query === query ? result : undefined
  const slot = picked && picked.query === query && current?.slots?.includes(picked.slot) ? picked.slot : undefined
  const chosenService = catalog?.services.find((service) => service.id === serviceId)
  const chosenBarber = catalog?.barbers.find((barber) => barber.id === barberId)

  const onTaken = () => {
    setTaken(query)
    setPicked(undefined)
    setResult(undefined)
    setAttempt((n) => n + 1)
    setStep(1)
  }

  if (catalogFailed) {
    return (
      <>
        <h1>Book a chair</h1>
        <Problem onRetry={retry}>The shop list did not load.</Problem>
      </>
    )
  }
  if (!catalog) return <Loading>Opening the shop. The first visit can take a minute.</Loading>
  if (catalog.services.length === 0) return <Notice>No services are listed yet.</Notice>

  return (
    <>
      <h1>Book a chair</h1>
      <p className="lede">Pick a time, then pay a RM10 deposit to hold it. The deposit comes off the price.</p>
      <Steps current={step} labels={STEPS} />

      <div className="flow with-summary">
        <div>
          {step === 0 && (
            <section className="paper">
              <h2 ref={heading} tabIndex={-1}>
                Choose a service
              </h2>
              <fieldset>
                <legend className="sr">Service</legend>
                <div className="services">
                  {catalog.services.map((service) => (
                    <label className="choice" key={service.id}>
                      <input
                        type="radio"
                        name="service"
                        checked={serviceId === service.id}
                        onChange={() => setServiceId(service.id)}
                      />
                      <span className="name">{service.name}</span>
                      <span className="leader" aria-hidden="true" />
                      <span className="length">{service.durationMin} min</span>
                      <span className="price">{money(service.priceSen)}</span>
                    </label>
                  ))}
                </div>
              </fieldset>
              <div className="actions">
                <button type="button" className="grow" disabled={serviceId === undefined} onClick={() => setStep(1)}>
                  Continue
                </button>
              </div>
            </section>
          )}

          {step === 1 && (
            <section className="paper">
              <h2 ref={heading} tabIndex={-1}>
                Pick a barber and a time
              </h2>
              <fieldset>
                <legend>Barber</legend>
                <div className="chips">
                  {[{ id: undefined, displayName: 'Anyone free' }, ...catalog.barbers].map((barber) => (
                    <label className="choice" key={barber.id ?? 'any'}>
                      <input
                        type="radio"
                        name="barber"
                        checked={barberId === barber.id}
                        onChange={() => setBarberId(barber.id)}
                      />
                      {barber.displayName}
                    </label>
                  ))}
                </div>
              </fieldset>

              <DayPicker dates={dates} value={date} onChange={setDate} />

              <section aria-live="polite">
                <h2>Free times on {dateParts(date).long}</h2>
                {taken === query && !slot && <Notice tone="error" alert>Someone just took that time. Pick another.</Notice>}
                {!current ? (
                  <Loading>Checking the appointment book…</Loading>
                ) : !current.slots ? (
                  <Problem onRetry={retry}>The free times did not load.</Problem>
                ) : current.slots.length === 0 ? (
                  <p className="muted">Nothing free on this day. Try another day or barber.</p>
                ) : (
                  <TimeGrid slots={current.slots} picked={slot} onPick={(time) => query && setPicked({ query, slot: time })} />
                )}
              </section>

              <div className="actions">
                <button type="button" className="quiet" onClick={() => setStep(0)}>
                  Back
                </button>
                <button type="button" className="grow" disabled={!slot} onClick={() => setStep(2)}>
                  Continue
                </button>
              </div>
            </section>
          )}

          {step === 2 && slot && chosenService && (
            <section className="paper">
              <h2 ref={heading} tabIndex={-1}>
                Your details
              </h2>
              <DetailsForm key={slot} service={chosenService} barber={chosenBarber} slot={slot} onTaken={onTaken} onBack={() => setStep(1)} />
            </section>
          )}
          {step === 2 && !slot && (
            <section className="paper">
              <Notice>That time is no longer available.</Notice>
              <button type="button" onClick={() => setStep(1)}>
                Pick another time
              </button>
            </section>
          )}
        </div>

        <aside className="summary" aria-label="Your booking so far">
          <h2>Booking slip</h2>
          <dl>
            <dt>Service</dt>
            <dd>{chosenService?.name ?? '—'}</dd>
            <dt>Barber</dt>
            <dd>{chosenBarber?.displayName ?? 'Anyone free'}</dd>
            <dt>When</dt>
            <dd>{slot ? `${dateParts(date).weekday} ${dateParts(date).day} ${dateParts(date).month}, ${clockTime(slot)}` : '—'}</dd>
            <dt>Price</dt>
            <dd>{chosenService ? money(chosenService.priceSen) : '—'}</dd>
          </dl>
          <div className="stub">
            <span>Pay now</span>
            <span>RM10 deposit</span>
          </div>
        </aside>
      </div>
    </>
  )
}

function Problem({ children, onRetry }: { children: string; onRetry: () => void }) {
  return (
    <Notice tone="error" alert>
      <p>{children} Check your connection, then try again.</p>
      <button type="button" onClick={onRetry}>
        Try again
      </button>
    </Notice>
  )
}

export default BookingPage
