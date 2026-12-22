-- AI keys follow the account too. The row rules from the first migration cover them: only the owner can read a row.
alter table public.items drop constraint items_kind_check;
alter table public.items add constraint items_kind_check
  check (kind in ('deck', 'card', 'schedule', 'review', 'focus', 'settings', 'key'));
