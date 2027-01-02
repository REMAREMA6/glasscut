# Spec Delta

## Purpose

Text that is never cut off and can be styled and timed.

## ADDED Requirements

### Requirement: No text limit
Text SHALL have no length limit and SHALL wrap inside the picture.

#### Scenario: No text limit
- **WHEN** a very long sentence is typed
- **THEN** every word is visible in the preview and the export

### Requirement: Many lines
Every text box SHALL accept and show several lines.

#### Scenario: Many lines
- **WHEN** the owner types a second line
- **THEN** both lines show while typing

### Requirement: Subtitle files
The owner SHALL import an SRT file.

#### Scenario: Subtitle files
- **WHEN** an SRT with ten entries is imported
- **THEN** ten texts appear at their times
