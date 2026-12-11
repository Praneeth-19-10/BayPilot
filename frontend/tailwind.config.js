/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: [
    "./index.html",
    "./src/**/*.{js,ts,jsx,tsx}",
  ],
  theme: {
    extend: {
      colors: {
        dark: {
          bg: '#0B0F17',
          surface: '#131A26',
          card: '#182232',
          border: '#243247',
          muted: '#1E2A3C',
          hover: '#223045'
        },
        brand: {
          teal: '#14B8A6',
          'teal-light': '#2DD4BF',
          'teal-dark': '#0F766E',
          'teal-subtle': '#134E4A'
        },
        ink: {
          primary: '#F8FAFC',
          secondary: '#94A3B8',
          muted: '#64748B'
        },
        status: {
          available: '#10B981',
          'available-subtle': '#064E3B',
          occupied: '#EF4444',
          'occupied-subtle': '#7F1D1D',
          reserved: '#F59E0B',
          'reserved-subtle': '#78350F',
          maintenance: '#6B7280',
          'maintenance-subtle': '#374151'
        }
      },
      fontFamily: {
        sans: ['Plus Jakarta Sans', 'Inter', 'system-ui', 'sans-serif'],
      },
      boxShadow: {
        'soft-sm': '0 2px 8px rgba(0, 0, 0, 0.35)',
        'soft-md': '0 8px 24px rgba(0, 0, 0, 0.45)',
        'soft-lg': '0 16px 40px rgba(0, 0, 0, 0.55)',
        'glow-teal': '0 0 20px rgba(20, 184, 166, 0.25)',
      }
    },
  },
  plugins: [],
}
