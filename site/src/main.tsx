import { createRoot } from 'react-dom/client';
import { About } from './pages/About';
import { Home } from './pages/Home';
import { HowItWorks } from './pages/HowItWorks';
import './index.css';

// Pages used to live at #how-it-works and #about; keep shared links working.
const moved = { '#how-it-works': '/how-it-works/', '#about': '/about/' }[window.location.hash];
const page = document.documentElement.dataset.page;

if (page === 'home' && moved) {
  window.location.replace(moved);
} else {
  const Page = page === 'about' ? About : page === 'how-it-works' ? HowItWorks : Home;
  createRoot(document.getElementById('root')!).render(<Page />);
}
