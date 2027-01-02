# Spec Delta

## Purpose

Clips, overlays, texts and sounds on tracks the owner can cut and move.

## ADDED Requirements

### Requirement: Several tracks
The owner SHALL have several video, text and audio tracks, each item dragged and trimmed freely.

#### Scenario: Several tracks
- **WHEN** two texts overlap in time
- **THEN** each has its own row and both can be moved and trimmed

### Requirement: Main clip tools
A main clip SHALL be sized, placed, filled, bordered, blurred, faded, replaced, or moved to an overlay track.

#### Scenario: Main clip tools
- **WHEN** the owner replaces a clip
- **THEN** the new video takes its place with the same edits

### Requirement: Story mode
The owner SHALL organise clips into named sections, from blank or from a script.

#### Scenario: Story mode
- **WHEN** a section is moved
- **THEN** all its clips move together
