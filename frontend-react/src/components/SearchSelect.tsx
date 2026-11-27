import {
  Children,
  Fragment,
  isValidElement,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type CSSProperties,
  type KeyboardEvent,
  type ReactNode,
} from 'react'
import { createPortal } from 'react-dom'
import './search-select.css'

/** One choice. `group` heads a run of options (from an <optgroup>). */
export interface Choice {
  value: string
  label: string
  disabled?: boolean
  group?: string
}

interface Props {
  id?: string
  name?: string
  value?: string | number | null
  onChange?: (e: ChangeEvent<HTMLSelectElement>) => void
  /** <option> / <optgroup> children, exactly as a native <select> takes them. */
  children?: ReactNode
  /** Or the choices as data. */
  options?: Choice[]
  required?: boolean
  disabled?: boolean
  className?: string
  style?: CSSProperties
  title?: string
  placeholder?: string
  'aria-label'?: string
  autoFocus?: boolean
  /** Server-side search: called as the user types; the options passed in are then shown as they are. */
  onQuery?: (q: string) => void
  /** With onQuery: how many records match in all, when more exist than were loaded. */
  total?: number
  loading?: boolean
}

/** Plain text of a node: option labels are often built from several pieces. */
function textOf(node: ReactNode): string {
  if (node == null || typeof node === 'boolean') return ''
  if (typeof node === 'string' || typeof node === 'number') return String(node)
  if (Array.isArray(node)) return node.map(textOf).join('')
  if (isValidElement<{ children?: ReactNode }>(node)) return textOf(node.props.children)
  return ''
}

/** Reads <option>s (also inside fragments and <optgroup>s) into choices. */
function readOptions(children: ReactNode, group?: string, out: Choice[] = []): Choice[] {
  Children.toArray(children).forEach((child) => {
    if (!isValidElement<{ children?: ReactNode; value?: unknown; disabled?: boolean; label?: string }>(child)) return
    if (child.type === Fragment) return void readOptions(child.props.children, group, out)
    if (child.type === 'optgroup') return void readOptions(child.props.children, child.props.label, out)
    if (child.type === 'option') {
      const label = textOf(child.props.children)
      out.push({ value: child.props.value === undefined ? label : String(child.props.value), label, disabled: !!child.props.disabled, group })
    }
  })
  return out
}

/**
 * A drop-in for <select>: the field only takes a value from the list, the list opens with every
 * choice, and typing narrows it. onChange receives an event-like object with target.value, so
 * handlers written for a native select keep working.
 */
export function SearchSelect({ id, name, value, onChange, children, options, required, disabled, className, style, title, placeholder, autoFocus, onQuery, total, loading, ...rest }: Props) {
  const choices = useMemo(() => options ?? readOptions(children), [options, children])
  const current = value == null ? '' : String(value)
  // The empty option is the placeholder ("Choose…", "All …"), not a choice to search.
  const blank = choices.find((c) => c.value === '')
  const real = choices.filter((c) => c.value !== '')
  const selected = choices.find((c) => c.value === current && c.value !== '')

  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [active, setActive] = useState(0)
  const [rect, setRect] = useState<DOMRect | null>(null)
  const wrap = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const list = useRef<HTMLUListElement>(null)
  const listId = useId()

  const q = query.trim().toLowerCase()
  const shown = useMemo(() => {
    const terms = q.split(/\s+/).filter(Boolean)
    const hits = terms.length === 0 || onQuery ? real : real.filter((c) => terms.every((t) => `${c.label} ${c.group ?? ''}`.toLowerCase().includes(t)))
    // Clearing back to the placeholder stays possible when the field is optional.
    return blank && !required && terms.length === 0 ? [blank, ...hits] : hits
  }, [q, real, blank, required, onQuery])

  const place = () => wrap.current && setRect(wrap.current.getBoundingClientRect())
  useLayoutEffect(() => {
    if (!open) return
    place()
    const on = () => place()
    window.addEventListener('resize', on)
    window.addEventListener('scroll', on, true)
    return () => {
      window.removeEventListener('resize', on)
      window.removeEventListener('scroll', on, true)
    }
  }, [open])

  useEffect(() => {
    if (!open) return
    const away = (e: MouseEvent) => {
      const t = e.target as Node
      if (!wrap.current?.contains(t) && !list.current?.contains(t)) close()
    }
    document.addEventListener('mousedown', away)
    return () => document.removeEventListener('mousedown', away)
  }, [open])

  useEffect(() => {
    list.current?.querySelector<HTMLElement>(`[data-i="${active}"]`)?.scrollIntoView({ block: 'nearest' })
  }, [active, open])

  const openList = () => {
    if (disabled) return
    setOpen(true)
    setQuery('')
    onQuery?.('')
    const at = shown.findIndex((c) => c.value === current)
    setActive(at < 0 ? 0 : at)
  }
  const close = () => {
    setOpen(false)
    setQuery('')
    onQuery?.('')
  }
  const pick = (c: Choice) => {
    if (c.disabled) return
    close()
    if (c.value !== current) onChange?.({ target: { value: c.value, name }, currentTarget: { value: c.value, name } } as unknown as ChangeEvent<HTMLSelectElement>)
  }
  const step = (dir: 1 | -1) => {
    if (shown.length === 0) return
    let i = active
    for (let n = 0; n < shown.length; n++) {
      i = (i + dir + shown.length) % shown.length
      if (!shown[i].disabled) break
    }
    setActive(i)
  }
  const key = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      if (!open) return openList()
      step(e.key === 'ArrowDown' ? 1 : -1)
    } else if (e.key === 'Enter') {
      if (!open) return
      e.preventDefault()
      const c = shown[active]
      if (c) pick(c)
    } else if (e.key === 'Escape') {
      if (open) {
        e.preventDefault()
        e.stopPropagation()
        close()
      }
    } else if (e.key === 'Tab') {
      close()
    }
  }

  const shownText = open ? query : selected?.label ?? ''
  const hint = placeholder ?? blank?.label ?? 'Choose…'
  let lastGroup: string | undefined

  return (
    <div ref={wrap} className={`search-select${open ? ' open' : ''}${disabled ? ' disabled' : ''}${className ? ' ' + className : ''}`} style={style} title={title}>
      <input
        ref={input}
        id={id}
        type="text"
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-label={rest['aria-label']}
        autoComplete="off"
        autoFocus={autoFocus}
        disabled={disabled}
        value={shownText}
        placeholder={open && selected ? selected.label : hint}
        onFocus={openList}
        onClick={() => !open && openList()}
        onChange={(e) => {
          if (!open) setOpen(true)
          setQuery(e.target.value)
          onQuery?.(e.target.value)
          setActive(0)
        }}
        onKeyDown={key}
      />
      <span className="search-select-caret" aria-hidden onMouseDown={(e) => (e.preventDefault(), open ? close() : (input.current?.focus(), openList()))}>
        ▾
      </span>
      {/* Lets the browser's own required-field check see the value. */}
      <input className="search-select-native" tabIndex={-1} aria-hidden name={name} required={required} disabled={disabled} value={selected ? current : ''} onChange={() => {}} onFocus={() => input.current?.focus()} />
      {open &&
        rect &&
        createPortal(
          <ul
            ref={list}
            id={listId}
            role="listbox"
            className="search-select-list"
            style={{ left: rect.left, width: Math.max(rect.width, 220), ...(window.innerHeight - rect.bottom < 260 && rect.top > 260 ? { bottom: window.innerHeight - rect.top + 2 } : { top: rect.bottom + 2 }) }}
            onMouseDown={(e) => e.preventDefault()}
          >
            {loading && shown.length === 0 && <li className="search-select-empty">Loading…</li>}
            {!loading && shown.length === 0 && <li className="search-select-empty">{q ? `No match for "${query.trim()}"` : 'Nothing to choose from'}</li>}
            {shown.map((c, i) => {
              const head = c.group && c.group !== lastGroup ? c.group : null
              lastGroup = c.group
              return (
                <Fragment key={`${c.group ?? ''}:${c.value}:${i}`}>
                  {head && <li className="search-select-group">{head}</li>}
                  <li
                    role="option"
                    data-i={i}
                    aria-selected={c.value === current}
                    aria-disabled={c.disabled}
                    className={`${i === active ? 'active ' : ''}${c.value === current ? 'selected ' : ''}${c.disabled ? 'disabled ' : ''}${c.value === '' ? 'placeholder' : ''}`}
                    onMouseEnter={() => setActive(i)}
                    onClick={() => pick(c)}
                  >
                    {c.label}
                  </li>
                </Fragment>
              )
            })}
            {onQuery
              ? total != null && total > real.length && <li className="search-select-count">Showing {real.length} of {total} · type to search</li>
              : real.length > 8 && <li className="search-select-count">{q ? `${shown.filter((c) => c.value !== '').length} of ${real.length}` : `${real.length} choices · type to search`}</li>}
          </ul>,
          document.body,
        )}
    </div>
  )
}
