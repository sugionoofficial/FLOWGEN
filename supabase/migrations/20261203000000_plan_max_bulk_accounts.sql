-- Data-driven bulk account limit per subscription plan.
-- Replaces the fragile plan-name/code string matching in BulkFlowConfig.maxAccounts
-- with an explicit per-plan value. NULL / 0 means "use the code-name fallback".
ALTER TABLE public.subscription_plans
    ADD COLUMN IF NOT EXISTS max_bulk_accounts INTEGER;

-- Turbo / unlimited → semua akun tersedia (maks slot = 8).
UPDATE public.subscription_plans SET max_bulk_accounts = 8 WHERE code = 'turbo';
-- Pertamax → 5 akun.
UPDATE public.subscription_plans SET max_bulk_accounts = 5 WHERE code = 'pertamax';
-- Premium → 3 akun.
UPDATE public.subscription_plans SET max_bulk_accounts = 3 WHERE code = 'premium';
