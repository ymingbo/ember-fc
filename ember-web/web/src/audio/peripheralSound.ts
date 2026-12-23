import bankUrl from './mechanical.wav?url';
import clips from './mechanical.json';

// CC0 recording excerpts, indexed in original sample frames. decodeAudioData
// may resample the bank, so start and duration are given in seconds.
const sampleRate = 24000;
type Clip = keyof typeof clips;
type Channel = 'floppy' | 'printer' | 'tape' | 'motor';
type Voice = { source: AudioBufferSourceNode; gain: GainNode; start: number; end: number };

export class PeripheralSound {
  private bank?: AudioBuffer;
  private voices = new Map<Channel, Voice>();
  private lastPrint = 0;
  /* 换机/复位后的抑制窗口（AudioContext 时间戳，秒）。
     开机时核心会重置或推进 printer activity，若直接当新事件就会「开机误响一声」。
     对齐安卓 PeripheralSound.resetPrinter 的 printerSuppressUntil（那里是 1000ms）。 */
  private printerSuppressUntil = 0;
  private writes: number[] = [];
  private motors: boolean[] = [];
  private variant = 0;
  private seekIndex = 0;
  private nextSeek = 0;

  constructor(private readonly ctx: AudioContext, private readonly output: AudioNode) {
    void fetch(bankUrl).then(response => {
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      return response.arrayBuffer();
    }).then(bytes => ctx.decodeAudioData(bytes)).then(audio => {
      this.bank = audio;
    }).catch(error => console.warn('外设录音载入失败', error));
  }

  private fade(channel: Channel) {
    const voice = this.voices.get(channel);
    if (!voice) return;
    this.voices.delete(channel);
    const now = this.ctx.currentTime;
    voice.gain.gain.setTargetAtTime(0, now, .008);
    voice.source.stop(now + .04);
  }

  private start(channel: Channel, clip: Clip, loop = false) {
    if (!this.bank || this.ctx.state !== 'running') return;
    this.fade(channel);
    const source = this.ctx.createBufferSource();
    source.buffer = this.bank;
    const gain = this.ctx.createGain();
    source.connect(gain).connect(this.output);
    const [offset, count] = clips[clip];
    const start = this.ctx.currentTime;
    const seconds = count / sampleRate;
    const voice = { source, gain, start, end: loop ? Infinity : start + seconds };
    this.voices.set(channel, voice);
    source.onended = () => {
      source.disconnect();
      gain.disconnect();
      if (this.voices.get(channel) === voice) this.voices.delete(channel);
    };
    if (loop) {
      source.loop = true;
      source.loopStart = offset / sampleRate;
      source.loopEnd = (offset + count) / sampleRate;
      source.start(start, source.loopStart);
    } else source.start(start, offset / sampleRate, seconds);
  }

  play(effect: 'insert' | 'eject' | 'write' | 'paper' | 'play' | 'record' | 'stop' | 'rewind') {
    if (effect === 'eject') this.fade('motor');
    const channel = effect === 'paper' ? 'printer' :
      effect === 'insert' || effect === 'eject' || effect === 'write' ? 'floppy' : 'tape';
    this.start(channel, effect);
  }

  resetPrinter(activity: number) {
    this.lastPrint = activity;
    /* 换机后 1 秒内不响：开机时核心已有的 activity 会被每帧调用看到，
       不抑制就会误判成一次新的打印动作，响一声「开机声」。 */
    this.printerSuppressUntil = this.ctx.currentTime + 1;
    this.fade('printer');
  }

  printer(activity: number, model: number) {
    const changes = activity ^ this.lastPrint;
    this.lastPrint = activity;
    if (!model || !changes) return;
    const now = this.ctx.currentTime;
    if (now < this.printerSuppressUntil) return;
    const voice = this.voices.get('printer');
    if (voice && voice.end > now + .025) return;
    if (changes & 0xffff) {
      const alternate = this.variant++ % 2;
      this.start('printer', model === 2 ? (alternate ? 'pin24b' : 'pin24') : (alternate ? 'pin9b' : 'pin9'));
    } else this.start('printer', 'feed');
  }

  drive(index: number, motor: boolean, writes: number) {
    const writing = writes !== (this.writes[index] ?? 0);
    const starting = motor && !this.motors[index];
    this.writes[index] = writes;
    this.motors[index] = motor;
    const now = this.ctx.currentTime;
    if (!this.motors.some(Boolean)) this.fade('motor');
    else if (!this.voices.has('motor')) this.start('motor', 'motor', true);
    if ((this.voices.get('floppy')?.end ?? 0) > now) return;
    if (writing) this.play('write');
    else if (starting || (motor && now >= this.nextSeek)) {
      this.start('floppy', this.seekIndex++ % 2 ? 'seek2' : 'seek');
      this.nextSeek = now + 1.15 + Math.random() * .7;
    }
  }

  stop() {
    for (const channel of this.voices.keys()) this.fade(channel);
    this.motors = [];
    this.nextSeek = 0;
  }
}
