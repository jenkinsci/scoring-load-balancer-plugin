# Contributing to the Scoring Load Balancer plugin

Thanks for helping out! This guide covers what is specific to this plugin.
For the general way of working in the Jenkins project, see
[Participate and Contribute](https://www.jenkins.io/participate/) and the
[default contributing guide](https://github.com/jenkinsci/.github/blob/master/CONTRIBUTING.md).

## Reporting issues

Bugs and feature requests are tracked in
[GitHub issues](https://github.com/jenkinsci/scoring-load-balancer-plugin/issues).
Please include your Jenkins and plugin versions and the scoring rules you have configured.

Security issues must not be reported on GitHub. Follow the
[Jenkins security process](https://www.jenkins.io/security/#reporting-vulnerabilities) instead.

## Building and testing

You need a JDK and Maven. The build checks for the versions it requires and
fails with a clear message if yours are too old.

Build the plugin and run all tests and static checks:

```sh
mvn clean verify
```

Run a single test class while working on a change:

```sh
mvn test -Dtest=ScoringLoadBalancerTest
```

Run a single test method:
```shell
mvn test -Dtest=ScoringLoadBalancerTest#methodName
```

The built plugin is written to `../target/scoring-load-balancer.hpi`.
You can install it from "Manage Jenkins" > "Plugins" > "Advanced settings",
or start a local Jenkins with the plugin already installed:

```sh
mvn hpi:run
```

Jenkins then runs at <http://localhost:8080/jenkins/>.

## Code style

Formatting is enforced with [Spotless](https://github.com/diffplug/spotless).
`mvn clean verify` fails when a file is not formatted. 

To fix the formatting, run:
```sh
mvn spotless:apply
```
To check the formatting, run: 
```sh
mvn spotless:check
```

## Pull requests

- Keep each pull request focused on one change, and link the issue it fixes.
- Add or update tests that show the change works. The tests use
  [JUnit 5](https://junit.org/junit5/) and the
  [Jenkins test harness](https://github.com/jenkinsci/jenkins-test-harness).
- The pull request title is used as the changelog entry, so describe the change
  from a user's point of view.
- Every pull request is built on [ci.jenkins.io](https://ci.jenkins.io/job/Plugins/job/scoring-load-balancer-plugin/).
  A release is published automatically when a pull request with a changelog label is merged;
  pull requests labelled `skip-changelog` don't trigger a release
  (see [continuous delivery of plugins](https://www.jenkins.io/doc/developer/publishing/releasing-cd/)).
