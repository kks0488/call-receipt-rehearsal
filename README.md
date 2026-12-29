# Call Receipt

Can two players hear the same call and still move at different times? Pick an opponent, check how much one series changes the evidence, and turn a cue into a two-player drill. Lock the answers separately, reveal the receipt, then change the call and play again.

## Walkthrough

Open the demo in a modern desktop browser. The server starts preparing SEN Otters and 100 Thieves GC as soon as it starts. Follow the series count or choose **Open standalone practice** while you wait. Use **Opponent report** to return. Start each walkthrough in a fresh browser window.

### Haven · Spycam (video walkthrough)

1. Select **SEN Otters** (55796) → **Sentinel positions** → **Haven** → **Defense** → **Spycam** → **Latest team name**. Check 14/70 rounds, 13/14 casts in one square and 5/5 series checks. If you expand **Check one series at a time**, collapse it again. Open **Compare two rounds**, keep the repeat and exception, choose **Unknown · awaiting film review** and leave the label blank. Select **Bring both rounds to rehearsal**.
2. Enter `Right passage. Move after Spycam.` Tap the right third of **Intended spot** if you want a coach marker. Set Entry and Cover to **Hold**. Choose **Lock & start rehearsal** locally, or **Lock & invite players** or **Pass one screen** on the private service.
3. As Entry, tap the left third and choose **When Spycam appears** and **Go now**. As Cover, tap the right third and choose **After cover confirms** and **Hold**. Lock each answer. Select **Reveal both answers** to see **Different sides**, **3/3** answer differences and **1/2** timing targets met. On one shared screen, click **Continue as A · Entry** after starting. Once Entry locks the answers, click **Continue as B · Cover**. Repeat these steps after each revised call.
4. Enter `A-site right passage. Hold at Spycam. Both move on confirmation.` Set both targets to **Hold** again and select **Try revised call**. Have both players tap the same spot near A in the right third and choose **After cover confirms** and **Hold**. Lock both and reveal. Expect **Where · Right · Right · Same**, **3/3 → 0/3** differences and **1/2 → 2/2** targets met. Identical taps give **Entry + Cover · Same spot**.

### Split · Haunt (same side on both attempts)

1. Start on SEN Otters (55796), Defense, Haunt, all maps. Under **All team names**, expand Split to see the 0/12 series. Switch to **Latest team name**. Lotus moves from 41/65 rounds to 12/28. Split moves from 15/45 to 15/33. The latest name is the last recorded label for a team ID. It does not verify roster continuity.
2. Rehearse Split under the latest name. Use `Right passage. Move after Haunt.` as a coach-authored example. Lock **Hold** for both roles. Have Entry tap the right third, choose the Haunt trigger and select **Go now**. Have Cover tap the right third, choose the confirmation trigger and select **Hold**. Reveal 2/3 differences and 1/2 locked targets met.
3. Revise to `Right passage. Hold at Haunt. Both move when cover confirms.` Set both targets again. Have both roles tap the right third and choose confirmation and **Hold**. Reveal 0/3 differences and 2/2 targets met. Another valid call can deliberately require different actions. Targets measure the decision at +1s only. Unset targets are unscored. Missing answers remain unknown.
4. The receipt keeps both times visible during replay. The drill assumes visibility at +1s and cover confirmation at +4s. A hold with confirmation as the release implies movement at +4s. An unclear release remains unclear. The route comes from the coach. The example demonstrates scripted answers.

### Operator check

Select **100 Thieves GC** → **Ascent** → **Defense** → **Operator starts & hits** → **Latest team name** (10/34 starts). Compare the freeze-end position with the first hit in each of the two time windows. Change the player or square. On a **Round start** card, open **Stable spot** to view the leave-one-series-out checks. Collapse **Stable spot**, then choose **Spot 2** under **Compare a spot** to view another cell.

A fresh window has a separate rehearsal. The hosted process keeps up to 512 recent windows in memory. A restart, idle shutdown or eviction clears that practice. Players can share one screen in turn or answer on separate devices.

## Practice on separate devices (private service only)

After judge sign-in, select **Compare two rounds** under **Sentinel positions**. Pick one repeat and one exception. Choose **Unknown** before film review. Select **Bring both rounds to rehearsal**. The square and circle mark the caster's positions on the selected map. The drill assumes a cue at +1s and a report from Cover at +4s.

Enter the call and timing targets. Tap the coach’s map to mark an optional **Intended spot**. Tap again to move it or use **Clear** to leave it unset. Select **Lock & invite players**. Give each player their own link. Share the room code separately. Keep the judge credentials on the coach device. The first browser to enter the code claims that role. Reload in the same browser to resume. The player sees the selected practice context, never the scouting report. The coach sees only which answers are locked until choosing **Reveal both answers**.

Under **Where will you go?**, tap the map once, then check the position and its Left, Mid or Right label. Tap again to move it, use the arrow keys on the focused map, or choose **Unknown** to remove it. Choose the trigger and the +1s action as before. **Lock my answers** seals all three choices. **Pass one screen** uses the same maps with a private handoff between roles.

### Reading the map receipt

- **Reveal both answers** shows Entry (arrow in a circle), Cover (shield in a square) and the optional coach target (cross in a diamond) on one outline. When positions overlap, a leader connects each displaced badge to the exact white anchor. The white dashed line joins the current player positions. The same shape key appears under the player and coach input maps. Site letters are reserved for plant areas.
- **Where** counts once in **Answers that differ**. Split the displayed outline’s bounding box into three equal vertical strips, with defense at the top. Left covers x below 1/3, Mid covers 1/3 through values below 2/3, and Right starts at 2/3. Two pins in the same strip agree, even at different heights. Pins in different strips disagree. A missing pin makes the comparison Unknown and leaves the distance unspecified.
- The percentage is the straight-line distance between player pins divided by the oriented map width, rounded to a whole percent (**<1%** for nonzero distances below 0.5%). It uses both axes at the same scale and excludes padding. A vertical or diagonal separation can exceed 100%. The coach pin and the distance do not affect the +1s timing score.
- The faint gold squares show recorded Sentinel caster positions on the chosen opponent, map, side and team-name scope. Brighter squares indicate more casts. A Sentinel drill uses that ability’s counts. Other openings use the combined Sentinel counts when available. These are 5 m caster cells. They cannot establish device placement, sightlines or a safe path. The outline is an occupancy diagram with approximate site labels. A pin anywhere in its rectangular bounds is a practice answer, with no walkability check. Standalone practice uses the Haven outline without opponent counts.

**Try revised call** keeps the same devices and clears both player answers and the optional target. Set the next targets for each attempt. After the next reveal, faded markers show the previous player answers and dotted lines connect them to this attempt. Uncheck **Previous pins** to hide them on your screen. A missing position has no marker. Only the last attempt is retained, and its coach pin is omitted. On phones the decision table follows the map and score, ahead of the per-player grades and call text. **Finish & scout another opening** or **Close room** revokes both invitations. Each room lasts at most 60 minutes from the first call, including revisions.

## Run locally

Use Gradle 8.13, JDK 17, a modern browser and internet access for dependencies and official data. From this directory run:

```sh
gradle run
```

Open http://127.0.0.1:8080. Wait until the terminal prints "Call Receipt listening on 127.0.0.1 port 8080" and keep that terminal open. Team data continues loading for a short while after the page opens; press Ctrl+C in the terminal to stop. If port 8080 is taken, run `PORT=8081 gradle run` on macOS or Linux and open http://127.0.0.1:8081. With both judge variables absent, the local default is an open loopback listener. Use **Lock & start rehearsal** locally. Never expose that listener. Setting only one variable or leaving either blank stops startup. The build uses Kotlin, Ktor and Gradle Kotlin DSL. Open this directory as a Gradle project in IntelliJ IDEA to inspect the code.

## Run the private service

Build from this directory with `docker build -t call-receipt .`. The container requires `JUDGE_USER` and `JUDGE_PASS` at runtime. Supply both through the host's secret settings. Use a unique username without a colon and a long random password. The image contains no credentials.

Use the included Render Blueprint with a single Free web service. Provide the two secrets when prompted. The image uses Render's HTTPS URL by default. For a different TLS proxy set `PUBLIC_ORIGIN` to the exact external HTTPS origin, including any nonstandard port and no path. Forward the Authorization and Origin headers. Keep the upstream private. Keep TCP health checks or use GET /healthz for an empty HTTP 200. The exact health request and the empty player form with its script and stylesheet are available without judge sign-in. Every coach and scouting request requires judge sign-in. The separate seat endpoint checks the invitation and device before returning any practice content. Verify the prompt in a fresh browser session and try a full rehearsal before sharing the address privately.

## Evidence and licensing

Only eligible participants may use the [official starter](https://github.com/cloud9esports/stl-hackathon-2026-grid-starter) for noncommercial hackathon use under its [data license](https://github.com/cloud9esports/stl-hackathon-2026-grid-starter/blob/main/LICENSE.md). The service fetches the pinned index and required compressed inputs over HTTPS from the official repository at startup and when a new opponent is selected. Opponent reports stay in memory. The background diagrams are precomputed.

Opening counts are computed from verified feeds at runtime. The hosted image also prepares JVM classes using an empty schedule. Keep these aggregates restricted to hackathon judging under the starter license.

Call Receipt isn't endorsed by Riot Games and doesn't reflect the views or opinions of Riot Games or anyone officially involved in producing or managing Riot Games properties. Riot Games, and all associated properties are trademarks or registered trademarks of Riot Games, Inc.

Two SHA-256 manifests follow the sorted series in that index. They contain only integrity digests. Incomplete reports can be retried. Keep the hosted results restricted to the organizers and judges. Stop data use when the license ends.

The frequency check counts a cue once per qualifying round from freeze end through one second, before the opening opposing-player kill. Practice requires at least 12 rounds, three hits and two series with a hit. The series check describes sensitivity to historical evidence. The drill scores the player's decision at one second against the coach's target. It makes no prediction about winning a round.

All 13 backgrounds come from the pinned match feeds. Count a player position once when its coordinates change from that player's previous recorded position in the same game, including the first observation. With at least 100,000 position observations on a map, use **1.25 m squares with at least 8 observations**. Below that cutoff, pool into **2.5 m squares with at least 2 observations**. Only Summit falls below the cutoff (17,626 observations). The coarser cells occupy two by two pixels in the common 1.25 m grid. These display thresholds reduce isolated trails on densely sampled maps and gaps on sparse maps. Keep the largest connected component, including diagonal neighbors. Trace the boundaries around the occupied cells and interior holes, rounding turns between adjacent edge midpoints. The dark gaps indicate insufficient observations. They cannot establish actual walls, passability, cover or elevation. The overlaid counts still use **5 m** squares. A short line connects a displaced number to its square.

The median player coordinates at round start determine **Defenders start** and **Attackers start**. Rotate the map to place defenders above attackers. For each completed plant, use the planting player's position. Group occupied 5 m bins up to two bins apart on each axis, allowing a one-bin gap. Keep groups with at least three plants and at least 2% of that map's plants. Site centers are the coordinate medians of each group, measured at 1.25 m cell centers. Plant events do not supply letters. We retain the previous right-to-left letter order (A, B, then C on Haven and Lotus) for those inferred centers. No game artwork or detailed location list is used. These summaries are for hackathon judging under the starter data license and are excluded from the code and creative licenses.

Original code is under the [MIT License](LICENSE). Original practice scenes, instructions and diagrams are [CC0](https://creativecommons.org/publicdomain/zero/1.0/). These grants exclude official data, data-derived map summaries and third-party marks.
