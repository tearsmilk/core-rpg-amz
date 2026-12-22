# NPC model converter

`bb2npc.py <model.bbmodel> <model_id> <pack>/assets/npc <rig_out_dir>`

- every bone with cubes becomes an item model `npc:<model_id>/<bone>` in the Shadersfy pack
- `<rig_out_dir>/<model_id>.json` holds bones, pivots and animations for Prisonyfy (`plugins/Prisonyfy/npc-models/`)

In game: `/npc create <id> <model_id>`, `/npc anim <id> <animation> [loop]`, `/npc idle <id> <animation>`.
