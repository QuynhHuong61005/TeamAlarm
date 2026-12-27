import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import '@fontsource-variable/inter';
import './index.css';
import { applyDocumentTheme, getInitialTheme } from './store/useAppStore';
import { AppMotionProvider } from './components/motion/MotionPrimitives';
import { App } from './App';

applyDocumentTheme(getInitialTheme());

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <AppMotionProvider>
        <App />
      </AppMotionProvider>
    </BrowserRouter>
  </StrictMode>,
);
