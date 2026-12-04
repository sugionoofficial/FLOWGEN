-- Admin Center → Provider: provider AI (pertama: Cloudflare Workers AI) dan
-- model-modelnya (LLM, Vision, Image) yang bisa dinyalakan / dimatikan.
--
-- Memakai tabel `providers` dan `models` yang sudah ada:
--   providers.code = 'cloudflare', providers.config.account_id = Account ID
--   models.category = kategori utama ('llm' | 'vision' | 'image'),
--   models.config.capabilities = semua kategori model (mis. ["llm","vision"]),
--   models.is_active = saklar ON/OFF model.
--
-- API token TIDAK disimpan di providers.config (bisa dibaca staff dari
-- aplikasi), melainkan di provider_secrets yang hanya bisa diakses edge
-- function (service role).

alter table public.models drop constraint if exists models_category_check;
alter table public.models add constraint models_category_check
  check (category = any (array['image', 'video', 'other', 'llm', 'vision']));

create table if not exists public.provider_secrets (
  provider_id uuid primary key references public.providers(id) on delete cascade,
  api_token text not null default '',
  updated_at timestamptz not null default now()
);

alter table public.provider_secrets enable row level security;
revoke all on public.provider_secrets from anon, authenticated;
grant all on public.provider_secrets to service_role;

insert into public.providers (code, name, description, integration_type, is_active, config)
values (
  'cloudflare',
  'Cloudflare Workers AI',
  'Model LLM, Vision, dan Image dari Cloudflare Workers AI.',
  'official_api',
  false,
  jsonb_build_object('account_id', '')
)
on conflict (code) do nothing;
