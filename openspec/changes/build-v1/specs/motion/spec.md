# Spec Delta

## Purpose

Movement, speed and framing over time.

## ADDED Requirements

### Requirement: Keyframes and reframing
Position, zoom, rotation and crop SHALL change over time by keyframes.

#### Scenario: Keyframes and reframing
- **WHEN** two crop keys are set
- **THEN** the frame travels between them in the export

### Requirement: Speed
Speed curves SHALL be editable, and slow motion SHALL be smooth.

#### Scenario: Speed
- **WHEN** a clip is slowed to a quarter
- **THEN** movement stays continuous, without repeated frames

### Requirement: Stabiliser
A shaky clip SHALL be steadied on the phone.

#### Scenario: Stabiliser
- **WHEN** the stabiliser is applied to shaky footage
- **THEN** measured frame-to-frame shake is lower
