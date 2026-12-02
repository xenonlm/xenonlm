-- Row-level security test: user B must not see or change user A's data.
-- Run it in the Supabase SQL editor (or with the MCP execute_sql). It creates two fake users, tries the attacks, and ends with an error ON PURPOSE,
-- so everything is rolled back and nothing is left behind. Read the line "RLS TEST PASSED" or "RLS TEST FAILED" in the error text.
do $$
declare
  a uuid := gen_random_uuid(); b uuid := gen_random_uuid(); ca uuid; n int; res text := ''; ok boolean := true;
begin
  insert into auth.users (id, aud, role, email, instance_id) values
    (a, 'authenticated', 'authenticated', 'rls-a@test.invalid', '00000000-0000-0000-0000-000000000000'),
    (b, 'authenticated', 'authenticated', 'rls-b@test.invalid', '00000000-0000-0000-0000-000000000000');
  insert into public.chats (user_id, title) values (a, 'A chat') returning id into ca;
  insert into public.messages (chat_id, user_id, role, content) values (ca, a, 'user', 'A private message');

  -- sanity: A sees its own chat and message
  set local role authenticated;
  perform set_config('request.jwt.claims', json_build_object('sub', a::text, 'role', 'authenticated')::text, true);
  select count(*) into n from public.chats where id = ca;       res := res || 'A reads own chat (want 1): ' || n || E'\n';     if n <> 1 then ok := false; end if;
  select count(*) into n from public.messages where chat_id = ca; res := res || 'A reads own message (want 1): ' || n || E'\n'; if n <> 1 then ok := false; end if;

  -- B tries to read and change A's data
  perform set_config('request.jwt.claims', json_build_object('sub', b::text, 'role', 'authenticated')::text, true);
  select count(*) into n from public.chats where id = ca;         res := res || 'B reads A chat (want 0): ' || n || E'\n';       if n <> 0 then ok := false; end if;
  select count(*) into n from public.messages where chat_id = ca; res := res || 'B reads A messages (want 0): ' || n || E'\n';   if n <> 0 then ok := false; end if;
  select count(*) into n from public.profiles where id = a;       res := res || 'B reads A profile (want 0): ' || n || E'\n';    if n <> 0 then ok := false; end if;
  update public.chats set title = 'hacked' where id = ca;         get diagnostics n = row_count; res := res || 'B updates A chat (want 0 rows): ' || n || E'\n';   if n <> 0 then ok := false; end if;
  update public.messages set content = 'hacked' where chat_id = ca; get diagnostics n = row_count; res := res || 'B updates A messages (want 0 rows): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  delete from public.messages where chat_id = ca;                 get diagnostics n = row_count; res := res || 'B deletes A messages (want 0 rows): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  delete from public.chats where id = ca;                         get diagnostics n = row_count; res := res || 'B deletes A chat (want 0 rows): ' || n || E'\n';   if n <> 0 then ok := false; end if;
  update public.profiles set display_name = 'hacked' where id = a; get diagnostics n = row_count; res := res || 'B updates A profile (want 0 rows): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  begin insert into public.messages (chat_id, user_id, role, content) values (ca, b, 'user', 'x'); res := res || 'B writes into A chat: ALLOWED (bad)' || E'\n'; ok := false;
  exception when others then res := res || 'B writes into A chat: blocked' || E'\n'; end;
  begin insert into public.messages (chat_id, user_id, role, content) values (ca, a, 'user', 'x'); res := res || 'B writes a message AS A: ALLOWED (bad)' || E'\n'; ok := false;
  exception when others then res := res || 'B writes a message as A: blocked' || E'\n'; end;
  begin insert into public.chats (user_id, title) values (a, 'spoof'); res := res || 'B creates a chat AS A: ALLOWED (bad)' || E'\n'; ok := false;
  exception when others then res := res || 'B creates a chat as A: blocked' || E'\n'; end;

  -- not signed in at all
  set local role anon; perform set_config('request.jwt.claims', '{}', true);
  begin select count(*) into n from public.chats; res := res || 'anon reads chats (want 0): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  exception when insufficient_privilege then res := res || 'anon reads chats: no permission (good)' || E'\n'; end;
  begin select count(*) into n from public.messages; res := res || 'anon reads messages (want 0): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  exception when insufficient_privilege then res := res || 'anon reads messages: no permission (good)' || E'\n'; end;
  begin select count(*) into n from public.profiles; res := res || 'anon reads profiles (want 0): ' || n || E'\n'; if n <> 0 then ok := false; end if;
  exception when insufficient_privilege then res := res || 'anon reads profiles: no permission (good)' || E'\n'; end;

  reset role;
  raise exception 'RLS TEST %', case when ok then 'PASSED' else 'FAILED' end || E'\n' || res;
end $$;
