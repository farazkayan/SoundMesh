import { GetIt, Layout, REPO } from '../Layout';

export function About() {
  return (
    <Layout
      page="about"
      opening={
        <div className="page-title">
          <h1>What if the phones we already have could be the speaker?</h1>
          <p>A question from an evening with friends, and the app that came out of it.</p>
        </div>
      }
    >
      <section id="story" className="band-pale">
        <div className="wrap split">
          <h2>One quiet phone, a table full of others</h2>
          <div className="prose">
            <p>
              We were sitting together, listening to music from a single phone. It was too quiet. Everyone in the room
              had a phone of their own lying on the table, and there was no way to tell them to play together.
            </p>
            <p>Why buy a speaker when there are already four in the room?</p>
          </div>
        </div>
      </section>

      <section id="lesson" className="band-ink">
        <div className="wrap statement">
          <h2>Sending sound is easy. Timing it is hard.</h2>
          <div className="columns">
            <p>
              Moving audio over Wi-Fi was the simple part. But when phones play even slightly apart, music sounds hollow,
              and a little more turns it into an echo.
            </p>
            <p>
              So the phones had to stop playing sound the moment it arrived. They needed a shared clock, and a moment to
              aim for. <a href="/how-it-works/">See how that works</a>.
            </p>
          </div>
        </div>
      </section>

      <section id="builders" className="band-white">
        <div className="wrap">
          <h2>Who built it</h2>
          <ul className="builders" data-enter="">
            <li>
              <a href="https://farazkh.dev">Faraz Kayan</a>
              <span>Co-creator, backend</span>
            </li>
            <li>
              <a href="https://mahinite.xyz">Arifeen Mahin</a>
              <span>Co-creator, front end</span>
            </li>
          </ul>
          <p className="lead">SoundMesh was made for the RevenueCat Shipaton Next Gen challenge.</p>
        </div>
      </section>

      <section id="open-source" className="band-pale">
        <div className="wrap split">
          <h2>Built in the open</h2>
          <div className="prose">
            <p>The code is on <a href={REPO}>GitHub</a> and free to use under the MIT licence.</p>
            <p>
              If something sounds off, <a href={`${REPO}/issues`}>report it</a> with your phone models and Android
              versions. You can also <a href={`${REPO}/blob/main/CONTRIBUTING.md`}>help improve the app</a>.
            </p>
          </div>
        </div>
      </section>

      <GetIt title="Bring your phones together" />
    </Layout>
  );
}
