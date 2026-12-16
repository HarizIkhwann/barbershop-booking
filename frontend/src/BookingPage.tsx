import { useEffect, useState } from 'react'
import { getJson, type Barber, type Service } from './api'
import DetailsForm from './DetailsForm'
import { bookableDates, clockTime, dateParts, partsOfDay } from './shopTime'

type Catalog = { services: Service[]; barbers: Barber[] }
type Result = { query: string; slots?: string[] }

const price = (sen: number) => `RM${(sen / 100).toFixed(sen % 100 ? 2 : 0)}`

function BookingPage() {
  const [dates] = useState(() => bookableDates())
  const [catalog, setCatalog] = useState<Catalog>()
  const [catalogFailed, setCatalogFailed] = useState(false)
  const [serviceId, setServiceId] = useState<number>()
  const [barberId, setBarberId] = useState<number>()
  const [date, setDate] = useState(dates[0])
  const [result, setResult] = useState<Result>()
  const [attempt, setAttempt] = useState(0)
  // The chosen time, remembered with the choices it was made under.
  const [picked, setPicked] = useState<{ query: string; slot: string }>()
  const [taken, setTaken] = useState<string>()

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
  }

  return (
    <>
      <div className="pole" aria-hidden="true" />
      <main>
        <header>
          <h1>Book a haircut</h1>
          <p>Pick a time, then pay a RM10 deposit to hold it.</p>
        </header>

        {catalogFailed ? (
          <Problem onRetry={retry}>The shop list did not load.</Problem>
        ) : !catalog ? (
          <p role="status">Opening the shop. The first visit can take a minute.</p>
        ) : catalog.services.length === 0 ? (
          <p>No services are listed yet.</p>
        ) : (
          <>
            <fieldset>
              <legend>Service</legend>
              <div className="services">
                {catalog.services.map((service) => (
                  <label key={service.id}>
                    <input
                      type="radio"
                      name="service"
                      checked={serviceId === service.id}
                      onChange={() => setServiceId(service.id)}
                    />
                    <span className="name">{service.name}</span>
                    <span className="length">{service.durationMin} min</span>
                    <span className="price">{price(service.priceSen)}</span>
                  </label>
                ))}
              </div>
            </fieldset>

            <fieldset>
              <legend>Barber</legend>
              <div className="chips">
                {[{ id: undefined, displayName: 'Anyone free' }, ...catalog.barbers].map((barber) => (
                  <label key={barber.id ?? 'any'}>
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
              <h2>Free times on {dateParts(date).long}</h2>
              {taken === query && !slot && <p role="alert">Someone just took that time. Pick another.</p>}
              {!current ? (
                <p>Checking the appointment book…</p>
              ) : !current.slots ? (
                <Problem onRetry={retry}>The free times did not load.</Problem>
              ) : current.slots.length === 0 ? (
                <p>Nothing free on this day. Try another day or barber.</p>
              ) : (
                partsOfDay(current.slots).map((part) => (
                  <div className="part" key={part.name}>
                    <h3>{part.name}</h3>
                    <ul>
                      {part.slots.map((slot) => (
                        <li key={slot}>
                          <button
                            type="button"
                            aria-pressed={picked?.query === query && picked?.slot === slot}
                            onClick={() => query && setPicked({ query, slot })}
                          >
                            {clockTime(slot)}
                          </button>
                        </li>
                      ))}
                    </ul>
                  </div>
                ))
              )}
            </section>

            {slot && chosenService && (
              <DetailsForm
                key={slot}
                service={chosenService}
                barber={chosenBarber}
                date={date}
                slot={slot}
                onTaken={onTaken}
              />
            )}
          </>
        )}
        <p>
          <a href="/staff">Staff login</a>
        </p>
      </main>
    </>
  )
}

function Problem({ children, onRetry }: { children: string; onRetry: () => void }) {
  return (
    <div role="alert">
      <p>{children} Check your connection, then try again.</p>
      <button type="button" onClick={onRetry}>
        Try again
      </button>
    </div>
  )
}

export default BookingPage
