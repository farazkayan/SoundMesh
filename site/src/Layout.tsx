import type { ReactNode } from 'react';
import { Footer } from './Footer';
import { useEntrances } from './motion';

export const REPO = 'https://github.com/farazkayan/SoundMesh';
export const DOWNLOAD = `${REPO}/releases/latest`;

export type Page = 'home' | 'how-it-works' | 'about';

const LINKS: { page: Page; href: string; label: string }[] = [
  { page: 'home', href: '/', label: 'Home' },
  { page: 'how-it-works', href: '/how-it-works/', label: 'How it works' },
  { page: 'about', href: '/about/', label: 'About' },
];

export function Phone({ src, alt, className = '' }: { src: string; alt: string; className?: string }) {
  return (
    <div className={`phone ${className}`}>
      <img src={src} alt={alt} width={720} height={1600} />
    </div>
  );
}

export function GetIt({ title }: { title: string }) {
  return (
    <section className="band-teal get">
      <div className="wrap" data-enter="">
        <h2>{title}</h2>
        <a className="button" href={DOWNLOAD}>Download for Android</a>
        <p>
          The download is an APK file on GitHub, so Android will ask you to allow the install. Put the same version on
          every phone.
        </p>
      </div>
    </section>
  );
}

/** `opening` sits beside the menu in the header; the rest of the page follows. */
export function Layout({ page, opening, children }: { page: Page; opening: ReactNode; children: ReactNode }) {
  useEntrances();
  return (
    <>
      <a className="skip" href="#main">Skip to content</a>
      <header className={page === 'home' ? 'opening' : 'opening opening-inner'}>
        <nav aria-label="Main">
          <a className="brand" href="/">SoundMesh</a>
          {LINKS.map((link) => (
            <a key={link.page} href={link.href} aria-current={link.page === page ? 'page' : undefined}>
              {link.label}
            </a>
          ))}
          <a className="nav-extra" href={REPO}>GitHub</a>
        </nav>
        {opening}
      </header>
      <main id="main">{children}</main>
      <Footer />
    </>
  );
}
