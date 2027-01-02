# Spec Delta

## Purpose

Layered sound that is shaped, not just laid under the video.

## ADDED Requirements

### Requirement: See the sound
Sounds SHALL show waveforms and snap to beats.

#### Scenario: See the sound
- **WHEN** a sound is dragged near a beat
- **THEN** it snaps to it

### Requirement: Ducking
Music SHALL be able to lower itself under speech.

#### Scenario: Ducking
- **WHEN** speech plays over music with ducking on
- **THEN** the music is quieter only while the speech lasts

### Requirement: Shaping
The owner SHALL keep a sound library and use EQ, reverb and bass boost.

#### Scenario: Shaping
- **WHEN** bass boost is applied
- **THEN** low frequencies are louder in the export
