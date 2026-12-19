# TaCZyfy

Paper 26.3 plugin, a port of the server side gun logic of [Timeless and Classics Zero](https://github.com/MCModderAnchor/TACZ). GPL 3.0, authors in CREDITS.md.

## Controls

- Right mouse button: fire (hold for automatic fire)
- Sneak: aim (lower spread and recoil, slower movement)
- Left mouse button or F: reload (inspect when the magazine is full)
- Sneak + F: switch fire mode

## Gunpacks

`plugins/TaCZyfy/gunpacks/<pack>/`

- `pack.yml`: namespace, guns (data file, name, model, lore, sounds), ammo (name, model, stack)
- gun data files use the TaCZ `*_data.json` format (comments allowed)
- TaCZ layout `data/<namespace>/data/guns/<id>_data.json` is picked up automatically

Supported from TaCZ gun data: ammo, ammo_amount, bolt, rpm, bullet (damage, extra_damage with armor_ignore, head_shot_multiplier and damage_adjust, speed, gravity, friction, pierce, bullet_amount, life, knockback, ignite, explosion, tracer_count_interval), reload (magazine and manual), draw_time, bolt_action_time, fire_mode, burst_data, recoil, inaccuracy, movement_speed, crawl_recoil_multiplier, fire_sound.

## Commands

- `/taczyfy give <player> <gun|ammo> [amount]`
- `/taczyfy list`
- `/taczyfy reload`
