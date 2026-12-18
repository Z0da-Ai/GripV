# باقة تدريب وتصدير نموذج GRIP AI المخصص (أوفلاين 100%)

هذه الباقة جاهزة لتدريب نموذج مفتوح المصدر **على مقاس GRIP AI بالكامل** (عربي مصري وفصحى + إنجليزي + أسلوب هادئ بدون لوم + فرضيات سلوكية + اختلاف بنّاء + إخراج JSON دقيق لجميع مهام التطبيق السبع)، ثم تصديره كملف **`.litertlm`** وتشغيله مباشرة داخل **Grip MAX** أوفلاين بدون إنترنت أو Gemini أو سيرفر.

## 1) اختيار القاعدة الأنسب (Sweet Spot)
- **الموصى به (الأنسب): `Qwen/Qwen3-1.7B`** — رخصة **Apache-2.0** (تحميل مباشر بدون قيود أو Token)، قدرة قوية في العربي والاستدلال وإخراج JSON بعد التدريب، ويعمل مباشرة داخل التطبيق.
- **الأخف للأجهزة الضعيفة: `Qwen/Qwen3-0.6B`** — أصغر وأسرع (~586 ميجابايت)، مناسب لو جهازك محدود الرام.
- **خيار بديل قوي: `google/gemma-3-1b-it` أو `google/gemma-4-E2B-it`** — يحتاج قبول شروط Gemma على Hugging Face وتعيين متغير البيئة `HF_TOKEN` وقت التدريب فقط.

> لا تضع `HF_TOKEN` داخل الكود أبداً؛ عيّنه في الطرفية عند الحاجة فقط: `export HF_TOKEN=your_token`.

## 2) التثبيت والتحقق من جودة البيانات
```bash
pip install -r requirements.txt
python evaluate_grip_model.py --dataset grip_seed_dataset.jsonl --schema dataset_schema.json
```

ملف `grip_seed_dataset.jsonl` يحتوي أمثلة بذرية متكاملة تغطي **كل المهام السبع** المتطابقة تماماً مع `GripAiSchemas.kt`:
`AGENT` • `CHUNK_TASK` • `LIFE_RESET` • `MIRROR_ANALYSIS` • `VERIFY_RECALL` • `DISTILL_MEMORY` • `SYNTHESIZE_CONSCIOUSNESS`.

> للإنتاج الفعلي، وسّع الملف إلى **2,000 – 15,000 مثال** بنفس التنسيق (مع أمثلة من أسئلتك الحقيقية ومواقف الضغط والتعافي بدون لوم)، وشغّل `evaluate_grip_model.py` بعد كل إضافة للتأكد من سلامة الـ JSON وعدم تسرب أي عبارات لوم أو ذنب.

## 3) التدريب بـ LoRA ودمج الأوزان
```bash
python train_lora.py \
  --base-model Qwen/Qwen3-1.7B \
  --dataset grip_seed_dataset.jsonl \
  --output-dir outputs/grip-lora \
  --merged-dir outputs/grip-merged \
  --epochs 4
```

## 4) التصدير إلى `.litertlm` للعمل أوفلاين على أندرويد
```bash
python export_litertlm.py \
  --model-dir outputs/grip-merged \
  --output-dir outputs/litertlm \
  --quantization dynamic_wi8_afp32
```

- خيار `dynamic_wi8_afp32` متوافق تماماً مع **LiteRT-LM 0.18.0** على CPU و GPU.
- لدمج النموذج **جوه التطبيق نفسه بحيث يتحمّل تلقائياً مع التثبيت بدون أي خطوة تحميل داخل التطبيق**:
  1. انسخ ملف `.litertlm` إلى المسار: `grip_model_pack/src/main/assets/models/grip_model.litertlm` (تأكد أن حجمه المضغوط أقل من **1.5 جيجابايت** ليتوافق مع حد `install-time` في Google Play Asset Delivery — مثل `Qwen3-1.7B` INT4 بحجم ~932 ميجابايت أو `Qwen3-0.6B` بحجم ~586 ميجابايت).
  2. ابنِ حزمة المتجر: `./gradlew :app:bundleRelease` وارفعها على Google Play — وبذلك يكتشفه التطبيق ويستخرجه ويشغّله تلقائياً عند أول فتح أوفلاين 100%!
- وللتجربة السريعة بدون إعادة بناء، يمكنك نقله لهاتفك والضغط على **«استيراد ملف .litertlm»** داخل لوحة GRIP AI.
