import { ClockTicks } from '../ClockTicks';
import { GetIt, Layout, Phone } from '../Layout';
import { TimingFigure } from '../TimingFigure';

export function HowItWorks() {
  return (
    <Layout
      page="how-it-works"
      opening={
        <div className="page-title">
          <h1>How SoundMesh works</h1>
          <p>One phone shares its music. The others join its room and play along on a shared clock.</p>
        </div>
      }
    >
      <section id="join" className="band-pale">
        <div className="wrap">
          <h2>From one phone to a full room</h2>
          <div className="walk" data-enter="">
            <figure>
              <Phone src="/img/create.webp" alt="Create Room screen with a field for the room name" />
              <figcaption><strong>Create a room.</strong> Name it on the phone that has the music. This phone is the host.</figcaption>
            </figure>
            <figure>
              <Phone src="/img/invite.webp" alt="Invite screen with a QR code and a six-digit room code" />
              <figcaption><strong>Show the code.</strong> The host displays a QR code and a six-digit room code.</figcaption>
            </figure>
            <figure>
              <Phone src="/img/join.webp" alt="Join Room screen with a six-digit code entered" />
              <figcaption><strong>Join in.</strong> Every other phone scans the QR code or types the six digits.</figcaption>
            </figure>
          </div>
        </div>
      </section>

    <section id="timing" className="band-teal">
      <div className="wrap">
        <h2>Every phone aims for the same instant</h2>
        <p className="lead">
          The host marks each slice of sound with the time it was captured. Every phone aims to play that slice
          350 ms after the mark, so a phone with a slow speaker simply starts sooner.
        </p>
        <TimingFigure />
      </div>
    </section>

    <section id="clocks" className="band-ink">
      <div className="wrap statement">
        <h2>Phone clocks never quite agree</h2>
        <ClockTicks />
        <div className="columns">
          <p>
            So each phone compares its clock with the host’s when it joins, and keeps comparing for as long as it
            stays in the room.
          </p>
          <p>
            Clocks also drift apart slowly. SoundMesh corrects that by adding or removing a few samples at a time.
            After a dropout, the phone lines itself up again.
          </p>
        </div>
      </div>
    </section>

    <section id="host" className="band-pale">
      <div className="wrap split">
        <h2>The host waits its turn too</h2>
        <div className="prose">
          <p>
            Your music app would normally play straight away, ahead of the other phones. While you share, SoundMesh
            turns the host’s media volume down to zero and plays the sound itself, in step with the room.
          </p>
          <p>
            It uses the alarm volume for this. Change it with the volume keys while SoundMesh is open. Both volumes
            go back to where they were when you stop.
          </p>
        </div>
      </div>
    </section>

    <section id="limits" className="band-white">
      <div className="wrap split">
        <h2>Know before you play</h2>
        <ul className="limits" data-enter="">
          <li><strong>Some apps block sharing.</strong> Android lets an app refuse audio capture. If yours does, the other phones stay silent.</li>
          <li><strong>Video will look early.</strong> The sound comes 350 ms after the picture, so SoundMesh suits music better than films.</li>
          <li><strong>Phones differ.</strong> Speakers, Wi-Fi and Android versions all affect how close the match is.</li>
          <li><strong>Android only.</strong> There is no iPhone version.</li>
        </ul>
      </div>
    </section>

      <GetIt title="Try it in your room" />
    </Layout>
  );
}
