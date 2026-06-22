import { useEffect, useState } from 'react'

export type ToastType = 'info' | 'success' | 'error'
interface Toast {
  id: number
  msg: string
  type: ToastType
}

let toasts: Toast[] = []
let nextId = 1
const listeners = new Set<(t: Toast[]) => void>()

function emit(): void {
  for (const l of listeners) l(toasts)
}

export function toast(msg: string, type: ToastType = 'info'): void {
  const t: Toast = { id: nextId++, msg, type }
  toasts = [...toasts, t]
  emit()
  setTimeout(() => {
    toasts = toasts.filter((x) => x.id !== t.id)
    emit()
  }, 4200)
}

export function Toasts(): JSX.Element {
  const [list, setList] = useState<Toast[]>(toasts)
  useEffect(() => {
    listeners.add(setList)
    return () => {
      listeners.delete(setList)
    }
  }, [])
  return (
    <div className="toasts">
      {list.map((t) => (
        <div key={t.id} className={`toast ${t.type}`} onClick={() => {
          toasts = toasts.filter((x) => x.id !== t.id)
          emit()
        }}>
          {t.msg}
        </div>
      ))}
    </div>
  )
}
