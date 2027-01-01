# Repairs

What went wrong when Encore moved to a new Nuvio version, and how it was solved. The repair agent reads this first and adds one entry at the end per repair; entries are never changed. Format:

    ## <Nuvio version>, <date>
    - Clash: <files, and the section of FORK.md they belong to>
    - Nuvio changed: <what, in one or two sentences>
    - Solved by: <what was changed, and why the behavior stays the same>
    - Next time: <what to look at first, or "nothing">

## 1.2.0, 2027-01-01
- Clash: none outside `.github/`. Merged without a clash but wrong: the install button (section 6) and the start screen (section 4). Done by hand, not by the repair agent.
- Nuvio changed: a cancelled install has its own branch in `UpdateInstallResultReceiver`, and the app starts with an animation that writes out "Nuvio".
- Solved by: our early return is gone and the button is freed in Nuvio's branch, so Nuvio's own clean-up runs again. Our `values/themes.xml` leaves the animation out, so the start screen shows the Encore wordmark.
- Next time: look for new artwork in `raw/` and `themes.xml`, and for Nuvio code placed after our hooks.
