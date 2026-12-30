# Project instructions

## Collaboration and documentation

- Record every requirements discussion and implementation in the repository's `docs/` folder so another person or agent can pick up the work.
- Read the relevant notes before starting. Update the existing topic file or create a descriptive Markdown file for a new topic.
- Capture requirements, decisions and their reasons, and open questions even when no code changes. As implementation progresses, record what changed, how it was verified, and any remaining work.

## Code implementation

- Before implementing, fixing, or refactoring any code in this project, read and apply `.agents/skills/ponytail/SKILL.md` automatically, even when the user does not explicitly invoke Ponytail.
- Use Ponytail's `full` level by default unless the user requests another level or disables it.

## Git workflow

- After completing any implementation, run the relevant checks, then stage and commit all related changes to git.
- Use a clear, concise commit message that summarizes the implementation.
- Do not commit if tests/checks fail, unless explicitly instructed.
