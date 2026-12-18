Place your trained or quantized `.litertlm` model file in this directory (for example: `grip_model.litertlm`).

Google Play Asset Delivery (`install-time` mode) automatically installs this pack WITH the app (up to 1.5 GB compressed download size per pack, 4 GB cumulative total), so users do NOT need to download anything after installing Grip MAX.

On first launch, `OnDeviceModelManager` automatically detects any `*.litertlm` file inside `assets/models/`, extracts it once into app-private storage, and initializes the LiteRT-LM engine offline.

Recommended models that fit inside the 1.5 GB install-time limit:
- `Qwen3-1.7B` INT4 (`dynamic_wi4b32_afp32`, ~932 MB) — best balance for fine-tuned GRIP AI
- `Qwen3-0.6B` INT8 (`Qwen3-0.6B.litertlm`, ~586 MB) — lightest option
