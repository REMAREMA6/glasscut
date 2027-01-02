# Proposal

## Why
The owner's agent prepares an edit as a project file, the owner finishes it by hand and sends it back so the agent learns. VN and CapCut do not let project files out. The app has grown feature by feature and needs one design so it can keep growing.

## What Changes
- One description of an edit, drawn by one renderer for both preview and export.
- A timeline of tracks in place of separate lists for clips, layers, texts, sounds and music.
- One place to add an effect.
- The remaining features, in the order in `tasks.md`.

## Capabilities

### New Capabilities
- `look`: The app looks like VN's screens in black and white glass.
- `timeline`: Clips, overlays, texts and sounds on tracks the owner can cut and move.
- `text`: Text that is never cut off and can be styled and timed.
- `motion`: Movement, speed and framing over time.
- `effects`: Effects and transitions with strength, start and length.
- `colour`: Colour, texture, layers of correction, masks and saved looks.
- `sound`: Layered sound that is shaped, not just laid under the video.
- `project-files`: The round trip between the owner's agent and the owner.
- `export`: What is seen is what is saved.

### Modified Capabilities

## Impact
A restructure of the app's code. Existing project files must keep opening. Media3 moves from 1.5.1 to 1.9.0 or later.
