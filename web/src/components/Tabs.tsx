import { useRef, type KeyboardEvent, type ReactNode } from 'react'
import { ErrorBoundary } from './ErrorBoundary'

export interface TabDef<Id extends string> {
  id: Id
  label: string
  panel: ReactNode
}

interface TabsProps<Id extends string> {
  tabs: TabDef<Id>[]
  selected: Id
  onSelect: (id: Id) => void
  label: string
  /** Rendered above the tab list, inside the same sticky bar (e.g. a compact score). */
  above?: ReactNode
}

/**
 * WAI-ARIA tabs with automatic activation. Arrow keys move between tabs, Home
 * and End jump to the ends, and only the selected tab is in the Tab order.
 */
export function Tabs<Id extends string>({ tabs, selected, onSelect, label, above }: TabsProps<Id>) {
  const refs = useRef(new Map<Id, HTMLButtonElement>())

  const focusAt = (index: number) => {
    const tab = tabs[(index + tabs.length) % tabs.length]
    if (!tab) return
    onSelect(tab.id)
    refs.current.get(tab.id)?.focus()
  }

  const onKeyDown = (event: KeyboardEvent, index: number) => {
    const moves: Record<string, number> = { ArrowRight: index + 1, ArrowLeft: index - 1, Home: 0, End: tabs.length - 1 }
    const target = moves[event.key]
    if (target === undefined) return
    event.preventDefault()
    focusAt(target)
  }

  return (
    <div>
      <div className="sticky top-0 z-20 border-b border-night-700 bg-night-900/95 backdrop-blur">
      {above}
      <div role="tablist" aria-label={label} className="grid grid-flow-col auto-cols-fr">
        {tabs.map((tab, index) => {
          const isSelected = tab.id === selected
          return (
            <button
              key={tab.id}
              ref={(el) => {
                if (el) refs.current.set(tab.id, el)
                else refs.current.delete(tab.id)
              }}
              role="tab"
              type="button"
              id={`tab-${tab.id}`}
              aria-selected={isSelected}
              aria-controls={`panel-${tab.id}`}
              tabIndex={isSelected ? 0 : -1}
              onClick={() => onSelect(tab.id)}
              onKeyDown={(e) => onKeyDown(e, index)}
              className={`min-h-12 px-1 font-display text-[15px] font-semibold uppercase tracking-wide transition-colors sm:text-base sm:tracking-wider ${
                isSelected
                  ? 'border-b-[3px] border-saffron-400 text-chalk'
                  : 'border-b-[3px] border-transparent text-mist hover:text-chalk'
              }`}
            >
              {tab.label}
            </button>
          )
        })}
      </div>
      </div>
      {tabs.map((tab) => (
        <div
          key={tab.id}
          role="tabpanel"
          id={`panel-${tab.id}`}
          aria-labelledby={`tab-${tab.id}`}
          hidden={tab.id !== selected}
          tabIndex={0}
          className="px-4 py-5"
        >
          {tab.id === selected ? <ErrorBoundary area={`the ${tab.label} tab`}>{tab.panel}</ErrorBoundary> : null}
        </div>
      ))}
    </div>
  )
}
