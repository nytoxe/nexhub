import { createRoot } from 'react-dom/client'
import { App } from './app'
import { Panel } from './panel'
import './styles.css'

const panel = location.hash === '#bandeau'
document.documentElement.classList.toggle('overlay', panel)
createRoot(document.getElementById('root')!).render(panel ? <Panel /> : <App />)
