import { useTheme } from '../lib/theme'
import type { ThemePreference } from '../lib/theme'

export function ThemeToggle({
  hideLabel = false,
  className = '',
}: {
  hideLabel?: boolean
  className?: string
}) {
  const { preference, resolvedTheme, setPreference } = useTheme()
  return (
    <label className={`theme-control ${className}`.trim()}>
      <span className={hideLabel ? 'visually-hidden' : 'theme-control__label'}>Tema</span>
      <span className="theme-control__field">
        <svg
          className="theme-control__icon"
          viewBox="0 0 24 24"
          width="16"
          height="16"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          {resolvedTheme === 'dark' ? (
            <path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5Z" />
          ) : (
            <>
              <circle cx="12" cy="12" r="4" />
              <path d="M12 2v2.2M12 19.8V22M4.9 4.9l1.6 1.6M17.5 17.5l1.6 1.6M2 12h2.2M19.8 12H22M4.9 19.1l1.6-1.6M17.5 6.5l1.6-1.6" />
            </>
          )}
        </svg>
        <select
          aria-label="Tema"
          value={preference}
          onChange={(event) => setPreference(event.target.value as ThemePreference)}
        >
          <option value="system">Sistema</option>
          <option value="light">Claro</option>
          <option value="dark">Escuro</option>
        </select>
      </span>
    </label>
  )
}
