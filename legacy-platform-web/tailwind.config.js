/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        ink: '#07111f',
        panel: '#0d1b2a',
        cyan: '#20c4d8',
        amber: '#f0a64a'
      }
    }
  },
  plugins: []
}
