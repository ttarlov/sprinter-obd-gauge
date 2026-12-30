# Agent workflow

Claude agents wrote this app under human direction. One session acted as coordinator and handed work to agents with narrow roles. Issues, reviews and decisions were committed as markdown in a private development repository, so any new session could pick up from the files.

## Roles

| Role | Work | Model tier |
|---|---|---|
| Coordinator | Plans, writes issues, settles disputes. Edits code only for very small fixes | Highest |
| Protocol and Bluetooth builders | Response parsing, connection handling | High |
| UI builder | Compose screens | Middle |
| Correctness and platform reviewers | Test quality, concurrency, Android behavior | High |
| Architecture reviewer, merge agent | Mostly scripted checks | Low |

Each builder worked in its own git worktree and could only change the paths its role owned. A script checked this.

## Path of a change

1. An issue file states the goal, the acceptance criteria and what is out of scope.
2. A builder implements it on a branch, with tests.
3. A reviewer starts with a fresh context. It gets the issue, the diff and a checklist, runs the code, and records its findings by severity. Apart from very small fixes, no agent reviews its own work.
4. A script merges the branch. It refuses if the approval predates the latest commit, then runs the build, tests, lint and screenshot comparison before and after the merge.

Review depth depended on the cost of being wrong. Anything that computes a displayed value got the fullest review, because a believable wrong number is the worst thing a gauge can show.

## Decisions kept by a person

- Confirming readings on the actual van
- Changing a frozen interface
- Pushing or publishing anything

## Problems the tests and reviews missed

- **Transmission temperature:** the first decode matched every parked reading and passed review. With the engine at operating speed the gauge jumped by tens of degrees within seconds. It was withdrawn, and the correct byte was found by logging the whole record through two drives. See the [OBD findings](hardware/om642-obd-findings.md).
- **Recording crash:** a regular expression that works on desktop Java is rejected by Android's regex engine. The Record button crashed on a real phone while every unit test passed.
- **Drag gestures:** the rearrangeable grid took thirteen rounds of fixes, all found by using it on a phone.

All three were found on real hardware, which is why hardware checks were mandatory.
