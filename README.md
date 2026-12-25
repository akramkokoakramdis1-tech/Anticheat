# AntiCheat 0.1.0 (Paper 26.3, Java 25)

## Status
- `core` (scoring, freeze, check maths, database, Discord): compiled with JDK 25, 25 tests pass.
- `plugin` (everything touching Paper): **never compiled or run**. The authoring sandbox could not reach the Paper repository.
- Not tested on a server, with Geyser/Floodgate, or with MySQL.

## Build
Either push this folder to a GitHub repository and download the `anticheat-jar` artifact from the Actions tab,
or run `mvn package` with JDK 25. Put the JAR in `plugins/` and restart. Try it on a test server first,
with `enabled: false` in freeze.yml until you trust the results.

## Implemented
Checks: reach, autoclicker, multiaura, speed, hover, fastplace, cheststealer.
Evidence history, confidence scoring, VL decay, temporary freeze, staff alerts, Discord webhooks,
SQLite/MySQL, commands, basic player GUI, Floodgate detection with Java/Bedrock profiles.
The only automatic action is the temporary freeze.

## Not implemented
- All other requested detections, including packet, exploit, X-ray, aim, velocity, NoFall, timer and ghost-client checks.
  Packet checks need a packet library such as PacketEvents; its 26.3 support has not been verified.
- A full physics engine. Movement checks instead stand down around special mechanics, so they miss
  cheats used in or near water, ice, slime, elytra, knockback and so on.
- GUI detail pages and statistics screens, database schema migration.
- Automated tests for the Paper layer.

## Configuration
config.yml (thresholds, alerts), detections.yml (per check), platforms.yml (Java/Bedrock),
freeze.yml, discord.yml, database.yml, messages.yml.
`anticheat.bypass` exempts a player and is off by default, including for ops.
