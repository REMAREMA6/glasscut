# Spec Delta

## Purpose

Colour, texture, layers of correction, masks and saved looks.

## ADDED Requirements

### Requirement: Colour controls
Curves, colour wheels, exposure, shadows, highlights and temperature SHALL be adjustable.

#### Scenario: Colour controls
- **WHEN** shadows are raised
- **THEN** dark areas brighten while bright areas hold

### Requirement: Texture
Grain, glow, vignette and sharpen SHALL be adjustable.

#### Scenario: Texture
- **WHEN** vignette is raised
- **THEN** the corners darken

### Requirement: Adjustment layers
One adjustment SHALL cover several clips.

#### Scenario: Adjustment layers
- **WHEN** a look is placed over three clips
- **THEN** all three change

### Requirement: Masks by hand
The owner SHALL draw masks and move them by keyframes. No AI cutout.

#### Scenario: Masks by hand
- **WHEN** a mask is drawn and keyed
- **THEN** it follows the keys

### Requirement: Presets
Effects and looks SHALL be saved and reused.

#### Scenario: Presets
- **WHEN** a saved preset is applied to another clip
- **THEN** it looks the same
