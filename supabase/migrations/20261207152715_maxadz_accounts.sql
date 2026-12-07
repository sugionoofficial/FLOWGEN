-- MaxAdz Video: akun MaxAdz (email + password) milik Owner/Admin.
-- Satu baris = satu akun. Baris dengan is_active = true dipakai semua
-- pelanggan untuk generate; dipilih edge function maxadz secara round-robin.
create table if not exists public.maxadz_accounts (
    id             bigint generated always as identity primary key,
    label          text        not null default '',
    email          text        not null unique,
    password       text        not null,
    access_token   text        not null default '',
    refresh_token  text        not null default '',
    token_expires_at timestamptz not null default now(),
    points         bigint      default null,
    status         text        not null default 'active',
    is_active      boolean     not null default false,
    last_error     text        not null default '',
    last_used_at   timestamptz default null,
    use_count      bigint      not null default 0,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);

alter table public.maxadz_accounts enable row level security;
revoke all on table public.maxadz_accounts from anon, authenticated;

-- service_role (dipakai edge function maxadz via PostgREST) wajib punya DML;
-- tanpa ini PostgREST menjawab 42501 "permission denied for table maxadz_accounts".
grant select, insert, update, delete on public.maxadz_accounts to service_role;
grant usage, select on sequence public.maxadz_accounts_id_seq to service_role;
