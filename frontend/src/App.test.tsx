import { render, screen } from '@testing-library/react'
import App from './App'

describe('App', () => {
  it('renderiza a fundação do Mirante', () => {
    render(<App />)

    expect(screen.getByRole('heading', { name: 'Mirante' })).toBeInTheDocument()
    expect(screen.getByText(/Fundação técnica/)).toBeInTheDocument()
    expect(screen.getByText(/Inteligência arquitetural/)).toBeInTheDocument()
  })
})
