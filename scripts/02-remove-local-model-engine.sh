#!/usr/bin/env bash
# Removes the on-device local model engine (llama.cpp / GGUF / Vulkan) from Sanuu7/AndroidHarness@afc5fce.
# Preserves: pty.cpp, adb_pairing.cpp, device_info.cpp, LocalPortProbe.kt, LocaleCommand.kt, router/ (9Router).
set -euo pipefail

rm -rf app/src/main/java/com/androidharness/app/local
rm -f app/src/main/java/com/androidharness/app/ui/settings/Local*.kt
rm -f app/src/main/cpp/gpu_unavailable.cpp app/src/main/cpp/local_chat.cpp app/src/main/cpp/local_model.cpp app/src/main/cpp/local_request.h app/src/main/cpp/local_unavailable.cpp app/src/main/cpp/safetensors_import.cpp
rm -rf local_gpu
rm -rf app/src/androidTest/java/com/androidharness/app/local scripts/local-model-smoke
rm -f app/src/main/res/values*/local_model_manager_strings.xml app/src/main/assets/licenses/llama.cpp.txt

echo "Remaining Kotlin imports to clean up:"
grep -rnE "com\.androidharness\.app\.local" app/src/ || true
echo "Done. Update settings.gradle.kts (line 17) and app/build.gradle.kts (remove :local_gpu & llama FetchContent)."
