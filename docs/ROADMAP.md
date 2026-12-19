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

- [x] Replace the local `:bonsai-core` module with the maintained
  [Acamol/bonsai](https://github.com/Acamol/bonsai) fork, pinned to commit
  `813875c5aea6748c82eada5b6c723356a05002fd` through JitPack. The fork preserves the upstream MIT
  license and contains the existing Captain qBit tree improvements.
