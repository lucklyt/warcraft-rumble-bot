---
name: warcraft-rumble-automation
description: Language-agnostic specification and automation guide for Warcraft Rumble (魔兽大作战). Covers UI landmark detection, coordinate mapping, state machine flows, combat card deployment mechanics, and seasonal event workflows.
metadata:
  author: ant-gravity
  version: "2.0.0"
  game: "Warcraft Rumble (魔兽大作战)"
---

# Warcraft Rumble Automation Specification

This document provides a complete, language-agnostic specification for automating Blizzard's **Warcraft Rumble** (魔兽大作战). Any automation bot or AI agent can use this guide to implement robust gameplay automation across any programming language (Python, Go, C#, Rust, TypeScript, etc.) or automation framework (ADB, scrcpy, desktop input).

---

## 1. Game State Model (FSM)

The core game loop operates as a deterministic Finite State Machine (FSM):

```mermaid
stateDiagram-v2
    [*] --> IdleState
    IdleState --> MatchmakingState: Select Mode / Enter Queue
    MatchmakingState --> BattleState: Match Found / Loading Complete
    BattleState --> SettlementState: Core Destroyed (Victory / Defeat)
    SettlementState --> IdleState: Claim Rewards / Return to Map
    
    IdleState --> RecoveryState: Unhandled Modal / Network Error
    BattleState --> RecoveryState: Timeout (>360s) / Session Error
    RecoveryState --> IdleState: Dismiss Dialog / Restart App
```

### State Descriptions
1. **Idle / Prepare**: Navigation on the world map, seasonal event discovery, selecting quest/PVP/co-op nodes, initiating matchmaking.
2. **Matchmaking**: Waiting in the matchmaking queue until both players/allies are matched and loading starts.
3. **Battle**: Reading in-combat energy, waiting for deployment opening, executing sequential drag-and-drop card placement to lanes.
4. **Settlement**: Detecting victory/defeat screens, skipping animations, collecting experience/gold awards, returning to the world map.
5. **Recovery**: Watchdog state for handling network retries, connection drops, unexpected pop-ups (level-ups, store promos), or restarting the application upon extended inactivity.

---

## 2. Coordinate System & Device Interaction

### 2.1 Base Coordinate Space
- **Reference Resolution**: `1080 x 1920` (Portrait 9:16).
- All coordinate landmarks in this specification assume `(1080, 1920)`.
- When targeting other resolutions or aspect ratios (e.g., 720x1280, 1080x2400):
  $$\text{Target } X = \text{Landmark } X \times \frac{\text{Actual Width}}{1080}$$
  $$\text{Target } Y = \text{Landmark } Y \times \frac{\text{Actual Height}}{1920}$$

### 2.2 Device Interaction Primitives
The implementation must support three basic primitives:
1. **Tap**: Click at `(x, y)`. Add slight randomized position offset ($\pm 5\text{px}$) for human-like input.
2. **Drag / Swipe**: Press at `(x1, y1)`, move smoothly to `(x2, y2)`, and release.
   - *Card Deployment Drag*: duration $\sim 100\text{ms}$.
   - *Menu / List Scroll*: duration $\sim 300\text{ms} - 500\text{ms}$.
3. **Capture**: Capture RGB frame buffer.

---

## 3. UI Recognition Standards

### 3.1 OCR-Based Navigation (Preferred for Text Elements)
Blizzard uses distinct, high-contrast typography. Use OCR (any local/fast engine) for text elements:
- OCR matching is naturally scale- and resolution-invariant.
- When an OCR target is detected, click the center point of its bounding box:
  $$\text{Center} = \left(\frac{x_{\min} + x_{\max}}{2}, \frac{y_{\min} + y_{\max}}{2}\right)$$

### 3.2 Vertical Region Filtering (Y-Range Scoping)
Prevent false positives when identical text keywords appear in multiple UI layers:
- **Bottom Navigation Bar**: Constrain search to bottom region ($Y > 1500$, or $Y > 0.8 \times \text{Height}$).
- **Modal Header Tabs**: Constrain search to upper-middle region ($0.25 \times \text{Height} \le Y \le 0.45 \times \text{Height}$).
- **Matchmaking Action Buttons**: Constrain search to bottom area ($Y > 1000$).

### 3.3 Visual Feature / Template Matching (For Graphic Icons)
For elements lacking distinct text (e.g., event entrance heads, map pins):
- Use normalized cross-correlation template matching (`TM_CCOEFF_NORMED`).
- Recommended match threshold: $\ge 0.80$.

---

## 4. UI Landmark Reference (1080x1920 Reference Space)

| Screen / Area | Target Element | Detection Criteria | Interaction / Target |
|---|---|---|---|
| **World Map** | PVP Navigation Button | OCR `"竞技"` in $Y \in [1513, 1900]$ | Tap detected center |
| **World Map** | Quest Navigation Button | OCR `"任务"` in $Y \in [1500, 1700]$ | Tap detected center |
| **World Map** | Seasonal Event Pin (Left) | Visual match event icon on left edge ($X < 200$) | Tap detected center; wait 2.0s for pan |
| **Event Map Area** | Floating Entrance Node | Visual match center gateway node ($X \sim 540, Y \sim 880$) | Tap detected center; wait 1.5s for modal |
| **Event Modal** | Top Tab Bar | OCR `"挑战"` (Challenges), `"任务"` (Tasks), `"奖励"` (Rewards) | Tap `"任务"` in $Y \in [0.25H, 0.45H]$ |
| **Event Task List** | Bottom Co-op Quest | OCR `"普通难度合作"` | If not found, swipe up from $(540, 1500)$ to $(540, 850)$ |
| **Match Queue** | Start Match Button | OCR `"队列"` or `"加入队列"` ($Y > 1000$) | Tap detected center; wait 15s |
| **In-Combat** | Hand Slot 1 | Slot center $(230, 1678)$ | Drag to lane drop zone |
| **In-Combat** | Hand Slot 2 | Slot center $(436, 1678)$ | Drag to lane drop zone |
| **In-Combat** | Hand Slot 3 | Slot center $(642, 1678)$ | Drag to lane drop zone |
| **In-Combat** | Hand Slot 4 | Slot center $(848, 1678)$ | Drag to lane drop zone |
| **In-Combat** | Lane Drop Zones | Left: $(300, 1200)$, Mid: $(540, 950)$, Right: $(780, 1200)$ | Release position for card drag |
| **Settlement** | Battle Complete Screen | Screen center tap | Tap $(540, 1200)$ to proceed |
| **Settlement** | Claim Award Button | OCR `"领取"` or visual match claim button | Tap detected center |
| **Any Screen** | Confirmation / Error Modal | OCR `"确定"`, `"重试"`, `"重新连接"`, `"继续"` | Tap detected button |

---

## 5. Automated Game Workflows

### 5.1 Seasonal Co-op Event Loop (e.g. Halloween, Winter, Special Bosses)
1. **Map Entry**:
   - Detect event beacon icon on left edge of the world map.
   - Tap beacon $\to$ Wait 2.0s for the game camera to smoothly pan to the event zone.
2. **Node Entrance**:
   - Detect floating event gateway node near center screen $(540, 880)$.
   - Tap node $\to$ Wait 1.5s for the event dialog popup.
3. **Tab Selection**:
   - If the dialog opens on the `"挑战"` (Challenges) tab, tap the `"任务"` (Tasks) tab in the upper region.
4. **List Scrolling**:
   - If `"普通难度合作"` (Normal Difficulty Co-op) is not visible, scroll down by dragging $(540, 1500) \to (540, 850)$.
5. **Start Co-op Match**:
   - Tap `"普通难度合作"`.
   - On the queue modal, tap `"队列"` / `"加入队列"`.
   - Transition to Battle state.
6. **Cycle**:
   - Settle battle, return to map, automatically repeat.

### 5.2 Daily PVE Quests
1. On World Map, tap bottom `"任务"` button.
2. OCR three available quest options.
3. Tap preferred unit card $\to$ Tap `"开始"` $\to$ Enter Battle.

### 5.3 PVP Ranked
1. On World Map, tap bottom `"竞技"` button.
2. Tap `"乱斗"` or PVP Start $\to$ Enter Queue $\to$ Enter Battle.

---

## 6. Combat Engine: Slot-Based Deployment

### 6.1 Mechanics
- **Hand Capacity**: 4 active card slots are displayed horizontally along the bottom of the combat screen.
- **Sequential Rotation Strategy**:
  - Maintain an index $k \in \{0, 1, 2, 3\}$.
  - Whenever energy resource is sufficient, drag the card at hand slot $k$ to an active lane target point.
  - Advance index: $k \leftarrow (k + 1) \pmod 4$.
- **Deck Cycling**: Dragging a card triggers an immediate card draw into that slot, ensuring continuous, automated troop generation without relying on unit artwork or specific deck rosters.

### 6.2 Deployment Trajectory
- **Start Position**: Slot coordinate $(X_k, 1678)$ where $X \in [230, 436, 642, 848]$.
- **Target Position**: Lane defensive anchors $(300, 1200)$, $(540, 950)$, or $(780, 1200)$.
- **Gesture Timing**: Swipe action with duration $\sim 100\text{ms}$.

---

## 7. Fault Tolerance & Exception Handling

1. **Battle Stagnation Watchdog**:
   - If in-combat state exceeds 360 seconds without conclusion, trigger forced restart of the game process.
2. **Screen Transition Settlement Delays**:
   - Add $0.3\text{s} - 0.5\text{s}$ pause after UI taps before capturing the next frame to accommodate client animation latency.
3. **Generic Modal Recovery**:
   - Periodically check for blocking overlay dialogs containing `"确定"`, `"继续"`, `"领取"`, or network retry `"重试"`, and tap their centers to unblock navigation.
