import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './app/App';
import { applyTheme, cachedAppearance } from './features/appearance/theme';
import './styles/index.css';

const root = document.getElementById('root');
if (!root) throw new Error('Missing #root element');

// Start in the colours this browser saw last, so the page doesn't change colour as it loads.
const lastSeen = cachedAppearance();
if (lastSeen) applyTheme(lastSeen);

createRoot(root).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
