# Spec Delta

## Purpose

Effects and transitions with strength, start and length.

## ADDED Requirements

### Requirement: Timed effects
Each effect SHALL have strength, start and length, and several SHALL work on one clip.

#### Scenario: Timed effects
- **WHEN** zoom blur and flash are placed on one clip
- **THEN** each appears only in its own time

### Requirement: The listed effects
Zoom blur, motion blur, whip, glitch, flash and decaying shake SHALL exist.

#### Scenario: The listed effects
- **WHEN** zoom blur is applied
- **THEN** edges streak away from the centre in preview and export

### Requirement: Transitions
There SHALL be more transitions, each with adjustable length.

#### Scenario: Transitions
- **WHEN** a transition is set to two seconds
- **THEN** it lasts two seconds
