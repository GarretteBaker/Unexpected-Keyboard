# Voice typing through a dictation server

When a dictation server is set in the settings ("Voice typing"), the voice
typing key no longer switches to the voice input method of the system. It
turns the microphone on and sends it to the server, which answers with the
text. Press the key again to stop. Pressing any other key also stops, keeping
what was said so far.

While you speak, the text of the current utterance is shown underlined and
can still change. It is entered for good when the utterance ends.

The first press asks for the microphone permission.

## Server

The server is the `/dictate` WebSocket of
[voice-claude](https://github.com/GarretteBaker/voice-claude) (`server/vox/dictate.py`),
which relays the audio to ElevenLabs Scribe. The ElevenLabs key stays on the
server. The keyboard only holds the address and a token that is accepted for
dictation and nothing else.

Protocol, as implemented in `dictation/Dictation.java`:

    client  {"type": "hello", "token": ...}
    server  {"type": "ready", "rate": 16000}
    client  binary messages: 16 kHz mono 16-bit little-endian PCM
    server  {"type": "partial", "text": ...}
    server  {"type": "final", "text": ...}
    client  {"type": "stop"}
    server  {"type": "done"}

## Testing on an emulator

Run `tools/dictate_dev.py` from voice-claude on the computer and set the
server address to `ws://10.0.2.2:8791/dictate`. In debug builds, if the file
`files/dictation_test.pcm` (raw 16 kHz mono 16-bit PCM) exists in the private
storage of the app, it is sent instead of the microphone:

    adb push speech.pcm /data/local/tmp/dictation_test.pcm
    adb shell run-as juloo.keyboard2.debug cp /data/local/tmp/dictation_test.pcm files/
