import { useId, type ButtonHTMLAttributes, type InputHTMLAttributes } from 'react'

const STYLES = {
  primary: 'bg-electric text-night hover:bg-[#6d9fff]',
  /** Only for paying. */
  gold: 'bg-gold text-night hover:bg-[#ffd673]',
  outline: 'border border-white/25 hover:border-electric',
  /** For what can't be undone. */
  danger: 'border border-coral/60 text-coral hover:border-coral hover:bg-coral/10',
}

export function Button({ look = 'primary', className = '', ...props }: ButtonHTMLAttributes<HTMLButtonElement> & { look?: keyof typeof STYLES }) {
  return <button type="button" {...props} className={`h-12 rounded-full px-5 font-bold disabled:cursor-default disabled:opacity-50 ${STYLES[look]} ${className}`} />
}

export function TextButton({ className = '', ...props }: ButtonHTMLAttributes<HTMLButtonElement>) {
  return <button type="button" {...props} className={`font-semibold text-electric hover:underline disabled:cursor-default disabled:opacity-50 ${className}`} />
}

export function TextField({ label, error, className = '', ...props }: InputHTMLAttributes<HTMLInputElement> & { label: string; error?: string }) {
  const id = useId()
  return (
    <div className={className}>
      <label htmlFor={id} className="mb-1.5 block text-sm text-text-mid">{label}</label>
      <input
        id={id}
        aria-invalid={Boolean(error)}
        aria-describedby={error ? `${id}-error` : undefined}
        {...props}
        className="h-12 w-full rounded-xl border border-outline bg-surface-high px-4 placeholder:text-text-mid aria-invalid:border-coral"
      />
      {error && <p id={`${id}-error`} className="mt-1.5 text-sm text-coral">{error}</p>}
    </div>
  )
}
