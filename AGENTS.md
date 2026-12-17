# Warcraft Rumble agent entrypoint

For game tasks, read `.agents/skills/warcraft-rumble/SKILL.md`, then the relevant activity child skill. Use `./rumble help` and `./rumble doctor` to inspect the runtime. Repository-local skills are usable directly; global installation and the GUI app are optional.

The agent interprets tasks, prepares decks, chooses modes, verifies activity counters and claims earned rewards. The Swift CLI supplies screenshots/OCR, ADB input and bounded combat. Do not invent an implemented automatic task planner.

Read `.agents/skills/warcraft-rumble/references/cli.md` before controlling the game. Prefer CLI over historical GUI instructions. Use original screenshot pixels. Do not change emulator resolution. Select the leader before importing its army. Use the user's default Thrall deck unless explicit task constraints conflict.

Run one battle, then check task progress before repeating. Stop after repeated failures or no progress and revise the plan; never loop indefinitely. Never purchase, upgrade or spend reward currency without authorization. Preserve the final army unless requested otherwise.

Development: `swift test --package-path native`; CLI bootstrap is `./rumble`. Keep GUI optional and share battle logic through RumbleCore. Preserve strict deployment rotation and energy waiting. Do not add Python as a combat runtime dependency.
