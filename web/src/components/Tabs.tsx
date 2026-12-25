import { useRef, type KeyboardEvent, type ReactNode } from 'react'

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
}

/**
 * WAI-ARIA tabs with automatic activation. Arrow keys move between tabs, Home
 * and End jump to the ends, and only the selected tab is in the Tab order.
 */
export function Tabs<Id extends string>({ tabs, selected, onSelect, label }: TabsProps<Id>) {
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
      <div
        role="tablist"
        aria-label={label}
        className="sticky top-[var(--scorebar-h,0px)] z-10 grid grid-cols-4 border-b border-night-700 bg-night-900/95 backdrop-blur"
      >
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
              className={`min-h-12 font-display text-base font-semibold uppercase tracking-wider transition-colors ${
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
          {tab.id === selected ? tab.panel : null}
        </div>
      ))}
    </div>
  )
}
