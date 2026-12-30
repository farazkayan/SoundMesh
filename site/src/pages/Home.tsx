import { DOWNLOAD, GetIt, Layout, Phone } from '../Layout';
import { ListenDemo } from '../ListenDemo';

export function Home() {
  return (
    <Layout page="home" opening={<>
        <div className="offer">
          <h1>Make your phones one speaker.</h1>
          <p>
            SoundMesh plays the music on one Android phone through every phone in the room, at the same moment.
          </p>
          <a className="button" href={DOWNLOAD}>Download for Android</a>
        </div>
        <div className="table">
          <div className="beat-rings" aria-hidden="true"><i /><i /><i /></div>
          <Phone className="phone-left" src="/img/join.webp" alt="Join screen with a six-digit room code entered" />
          <Phone className="phone-main" src="/img/home.webp" alt="SoundMesh home screen with Create Room and Join Room" />
          <Phone className="phone-right" src="/img/invite.webp" alt="Invite screen with a QR code and room code" />
        </div>
    </>}>
    <section id="listen" className="band-ink">
      <div className="wrap">
        <h2>Hear the difference</h2>
        <p className="lead">Four phones, one beat. Start it, then switch how they decide when to play.</p>
        <ListenDemo />
      </div>
    </section>

    <section id="start" className="band-pale">
      <div className="wrap start" data-enter="">
        <div className="phone">
          <div className="screens">
            <img src="/img/invite.webp" alt="The host’s invite screen: a QR code above a six-digit code" width={720} height={1600} />
            <img className="screen-first" src="/img/home.webp" alt="" width={720} height={1600} />
          </div>
        </div>
        <div>
          <h2>Start a room and let them in</h2>
          <ol>
            <li><strong>Create a room</strong> on the phone that has the music.</li>
            <li><strong>Scan the QR code</strong> with every other phone, or type the six-digit code.</li>
            <li><strong>Tap Start Audio Share</strong>, then press play in your music app.</li>
          </ol>
          <p>Someone arrives late? They can join while the music is playing.</p>
        </div>
      </div>
    </section>

    <section id="needs" className="band-white">
      <div className="wrap">
        <h2>What you need</h2>
        <dl className="needs" data-enter="">
          <div><dt>To share music</dt><dd>One phone with Android 10 or newer</dd></div>
          <div><dt>To join in</dt><dd>Each phone needs Android 7 or newer</dd></div>
          <div><dt>Network</dt><dd>The same Wi-Fi, or one phone’s hotspot</dd></div>
          <div><dt>Account</dt><dd>None</dd></div>
          <div><dt>Where the audio goes</dt><dd>Straight from phone to phone, not through a server</dd></div>
        </dl>
      </div>
    </section>

      <GetIt title="Got two phones? Try it." />
    </Layout>
  );
}
