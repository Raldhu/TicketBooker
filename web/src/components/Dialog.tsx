import { useEffect, useId, useRef, type ReactNode } from 'react'

/** Without [onClose] it can't be closed for now. */
export function Dialog({ title, badge, onClose, children }: { title: string; badge?: string; onClose?: () => void; children: ReactNode }) {
  const titleId = useId()
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current
    dialog?.showModal()
    return () => dialog?.close()
  }, [])
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault() // whoever opened it decides whether it closes
        onClose?.()
      }}
      // Chrome closes on a second Esc whatever onCancel says; if it still belongs on screen, open it again.
      onClose={(e) => e.currentTarget.isConnected && e.currentTarget.showModal()}
      className="m-auto max-h-[92dvh] w-full max-w-md overflow-y-auto rounded-3xl border border-outline bg-surface p-6 text-text-high backdrop:bg-black/70"
    >
      <div className="mb-4 flex items-center justify-between gap-3">
        <h2 id={titleId} className="text-xl font-bold">{title}</h2>
        {badge && <span className="shrink-0 rounded-full bg-gold px-3 py-1 text-xs font-bold text-night">{badge}</span>}
      </div>
      {children}
    </dialog>
  )
}
