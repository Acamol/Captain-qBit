# Roadmap

## Features

### Quick Settings tile

- [x] Add a Quick Settings tile that toggles alternative speed limits on the selected server, with
  the tile state reflecting the current mode.

### Share to Captain qBit

- [ ] Accept `ACTION_SEND` text so magnet links and torrent URLs shared from any app open the
  add-torrent flow.

## Maintainability

### Fork Bonsai

- [ ] Move the modified `:bonsai-core` implementation to a public fork of Bonsai and consume a
  pinned release instead. Evaluate Maven Central, JitPack, and building a pinned source checkout;
  verify the chosen approach works with CI and F-Droid before removing the local module. Preserve
  existing behavior and the upstream MIT license notice.
