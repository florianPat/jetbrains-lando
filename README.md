# Lando for JetBrains IDEs

Integrates [Lando](https://lando.dev) 3 apps into PhpStorm and the other JetBrains IDEs. It reads the
running containers, so it works with recipes (`lamp`, `drupal11`, ...), with `lando-compose` and with
plain `docker-compose` services alike.

## Features

**Tools › Lando** (in every JetBrains IDE, for a project with `.lando.yml` at its root):

- Start, Stop, Restart, Rebuild, Power Off
- Open in Browser: the URLs `lando info` reports
- Run Tooling: lists the app's tooling (`lando` help), asks for arguments, runs it in the Run tool window
- Toggle Xdebug: runs `xdebug-on`/`xdebug-off` or `xdebug debug|off` tooling; offers a snippet if the app has neither
- Import Database (`lando db-import`, for a dump inside the app folder) and Export Database (`lando db-export`)
- Configure IDE for Lando, also offered once when a project with a running app opens

**Run configuration "Lando"**: runs any Lando command with arguments, the counterpart of a VS Code task.
It works as a before-launch step too.

**Configure IDE for Lando** sets up, as far as the IDE has the plugin for it:

| What | How | Needs |
|---|---|---|
| PHP interpreter | Docker Compose interpreter in *exec* mode, built from the compose labels of the running PHP container (project name, Lando's generated files under `~/.lando/compose/<app>`, service) | PHP, PHP Docker, Docker |
| Path mappings | the container's real bind mounts (`docker inspect`), so apps that mount several directories, and none at the root, map correctly | PHP |
| PHP server for Xdebug | named after `PHP_IDE_CONFIG=serverName=...` in the container, else the first URL's host | PHP |
| Xdebug port | the container's `xdebug.client_port` is added to the IDE's debug ports | PHP |
| Language level | from the container's PHP version | PHP |
| Composer | runs the container's `composer` through the interpreter | PHP |
| PHPUnit | a configuration for the Lando interpreter: the first Composer project with `vendor/phpunit/phpunit` and its `phpunit.xml(.dist)` | PHP |
| PHPStan | the app's `vendor/bin/phpstan` run through the Lando interpreter, selected for the project, with its `phpstan.neon(.dist)` | PHP, PHPStan |
| Data sources | one per database published to the host, from `lando info` credentials or the database image's environment | Database Tools |

## Requirements

- Lando 3 and Docker on the `PATH` of the login shell
- PhpStorm or IntelliJ IDEA Ultimate 2026.2 or newer (build 262–263)

## Install

`./gradlew buildPlugin`, then **Settings › Plugins › ⚙ › Install Plugin from Disk…** and pick
`build/distributions/jetbrains-lando-<version>.zip`.

## Known limits

- The interpreter execs into the container Lando started. Start the app with Lando first: if the
  container is down, PhpStorm may try `docker compose` on Lando's generated files itself.
- After `lando rebuild` or a Landofile change, run **Configure IDE for Lando** again: the compose files
  and mounts may have changed.
- Lando's local database credentials end up in the data source URL; they are the app's defaults, not
  secrets, but do not share the IDE's `dataSources.local.xml`.
- PHPUnit gets one configuration per interpreter: in an app with several Composer projects (say
  `app/api` and `app/cms`), only the first is configured. Psalm and other quality tools are not
  configured.
- The PHP service is `php`, else `appserver`, else the first PHP-typed service.
- Tested on macOS. The Windows paths of Docker Desktop are handled and unit-tested, but not tried on a
  Windows machine.

## Development

```sh
./gradlew test                       # downloads PhpStorm 2026.2 once
./gradlew test -PplatformLocalPath=/Applications/PhpStorm.app   # or compile against an installed IDE
./gradlew runIde                     # a sandbox IDE with the plugin
```

`LandoIntegrationTest` configures a headless IDE for a real app and checks the interpreter, PHP
information read through it, the server, the Xdebug port and the data sources. It runs only when
`LANDO_IT_ROOT` names the directory of a running Lando app:

```sh
LANDO_IT_ROOT=~/work/shop ./gradlew test --tests '*LandoIntegrationTest*'
```

The pure logic (`core/LandoModel`, `core/PathUtil`) has no IDE dependencies and is covered by
`LandoModelTest`.

The interpreter setup follows the approach the
[DDEV plugin](https://github.com/ddev/ddev-intellij-plugin) used before it switched to `ddev exec`.

## License

Copyright 2026 Florian Patruck. Licensed under the [Apache License 2.0](LICENSE).
