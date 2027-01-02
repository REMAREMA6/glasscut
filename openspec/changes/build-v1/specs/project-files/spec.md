# Spec Delta

## Purpose

The round trip between the owner's agent and the owner.

## ADDED Requirements

### Requirement: Made outside
A project file written outside the app SHALL open and stay editable.

#### Scenario: Made outside
- **WHEN** the agent writes a file
- **THEN** it opens with every item editable

### Requirement: Sent back
The owner SHALL send back a small file with a list of changes.

#### Scenario: Sent back
- **WHEN** the owner trims a clip and saves changes
- **THEN** the list names the trim

### Requirement: Old files open
Newer versions of the app SHALL open older project files.

#### Scenario: Old files open
- **WHEN** a file from build 73 is opened later
- **THEN** nothing is lost
