-- Phone app: an optional second clip in which the learner says the English meaning.
-- The "process" function transcribes it (English) into written_english.
alter table public.vocab_items add column if not exists english_audio_path text;
