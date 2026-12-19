# Gun model converter

Converts Blockbench (bedrock format) gun models from TaCZ gunpacks into Java 26.3 item models for the Shadersfy pack.

- `bb2java.py <bbmodel> <id> <out>`: static model for GUI, third person, ground and item frame
- `bake.py <bbmodel> <id> <out> <animations.json>`: first person frames with arms for every animation, item definition that picks the frame from `custom_model_data` string `<animation>:<frame>`, animation table for TaCZyfy
- `render.py <model.json> <texture.png> <out.png> <rx,ry,rz> [arm.png]`: software preview

Source models in `src/` are from CS+ by lolokeia (https://modrinth.com/mod/tacz-cs), CC BY-NC 4.0.
