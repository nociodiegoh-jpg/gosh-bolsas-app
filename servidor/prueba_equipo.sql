-- Prueba en una base local y vacía (nunca en la de verdad): psql -v ON_ERROR_STOP=1 -f servidor/prueba_equipo.sql
create role anon; create role authenticated; create schema extensions; create extension pgcrypto schema extensions;
create table cuentas(id uuid primary key default gen_random_uuid(), usuario text unique, clave_hash text default '', token_hash text, es_admin boolean default false);
create table config(clave text primary key, valor text not null, cambiado timestamptz not null default now());
create table actividad(cuenta_id uuid, b timestamptz, perd smallint default 0, primary key(cuenta_id,b));
create function _cuenta_por_token(p_token text) returns cuentas language sql stable security definer set search_path to 'public','extensions'
as $$ select * from cuentas where token_hash = encode(digest(coalesce(p_token,''),'sha256'),'hex') limit 1 $$;
create function _es_admin(p_token text) returns boolean language sql security definer as $$ select coalesce((public._cuenta_por_token(p_token)).es_admin,false) $$;
insert into cuentas(usuario,token_hash,es_admin) select 'c'||i, encode(extensions.digest('t'||i,'sha256'),'hex'), i=1 from generate_series(1,10) i;
\ir equipo.sql
\ir equipo.sql
do $$
declare r jsonb; n int; i int; a int; z int;
begin
  -- apagado: no guarda ni responde nada
  r := equipo('t2', true, '{}', '[{"t":"bolsa","live":"Dora","en":150}]');
  assert r = '{"activo": false}', 'apagado'; assert (select count(*) from equipo_bolsas) = 0, 'apagado guarda';
  begin perform admin_equipo('t2', true); assert false, 'no admin'; exception when raise_exception then null; end;
  begin perform equipo('malo'); assert false, 'token'; exception when raise_exception then null; end;
  assert (admin_equipo('t1', true)->>'activo')::boolean, 'prende';
  -- aviso y llamada; quien avisó no se llama a sí mismo
  r := equipo('t2', true, '{}', '[{"t":"bolsa","live":"Dora In","tarjeta":"Dora","en":150,"hace":2}]'); assert r->>'ir' is null, 'propio';
  r := equipo('t3', true); assert r->'ir'->>'live' = 'Dora In' and (r->'ir'->>'en')::int between 145 and 148, 'llama '||r;
  r := equipo('t3', true); assert r->>'ir' is null, 'dos veces';
  r := equipo('t4', true, '{160}'); assert r->>'ir' is null, 'choca con su agenda';
  r := equipo('t4', false); assert r->>'ir' is null, 'ocupado';
  -- nivel 2: hasta 4 llamados
  for i in 4..9 loop perform equipo('t'||i, true); end loop;
  select count(*) into n from equipo_llamadas; assert n = 4, 'tope nivel 2: '||n;
  -- dos bolsas a la vez: se reparten
  update config set valor='3' where clave='equipo_nivel'; delete from equipo_llamadas; delete from equipo_bolsas;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"A","en":120},{"t":"bolsa","live":"B","en":125}]');
  for i in 2..9 loop perform equipo('t'||i, true); end loop;
  select count(*) filter (where live='a'), count(*) filter (where live='b') into a, z from equipo_llamadas; assert a = 4 and z = 4, 'reparto '||a||' '||z;
  -- muy tarde para llegar: no llama
  delete from equipo_bolsas; delete from equipo_llamadas; perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"C","en":30}]');
  assert equipo('t2', true)->>'ir' is null, 'tarde';
  -- vacíos: 3 avisos de otros, y se borran si alguien ve bolsa
  for i in 2..4 loop perform equipo('t'||i, false, '{}', '[{"t":"vacio","live":"Seco"}]'); end loop;
  assert equipo('t5')->'vacios'->0->>'live' = 'seco', 'vacio'; assert jsonb_array_length(equipo('t2')->'vacios') = 0, 'cuenta el propio';
  perform equipo('t2', false, '{}', '[{"t":"resultado","live":"Seco","gano":true,"moneda":"bc","cantidad":0.5}]');
  assert jsonb_array_length(equipo('t5')->'vacios') = 0, 'se borra'; assert (select valor from equipo_resultados limit 1) = 184.5, 'bc';
  -- ajuste: llamadas que rinden menos que trabajar solo -> baja; que rinden más -> sube; en 0 vuelve a probar
  delete from equipo_resultados; delete from equipo_llamadas;
  insert into actividad(cuenta_id,b) select id, now()-interval '5 minutes'*g from cuentas, generate_series(1,10) g;
  insert into equipo_resultados(cuenta_id,live,gano,valor) select id,'x',true,3000 from cuentas;
  insert into equipo_llamadas(cuenta_id,live,abre) select id,'x',now()-interval '5 minutes' from cuentas, generate_series(1,2);
  update config set valor='2', cambiado=now()-interval '31 minutes' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='1', 'baja';
  perform equipo('t2'); assert (select valor from config where clave='equipo_nivel')='1', 'espera 30 min';
  insert into equipo_resultados(cuenta_id,live,gano,valor,llamado) select id,'x',true,400,true from cuentas, generate_series(1,2);
  update config set cambiado=now()-interval '31 minutes' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='2', 'sube';
  update config set valor='0', cambiado=now()-interval '3 hours' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='1', 'reintenta';
  r := admin_equipo('t1'); assert (r->>'llamadas')::int = 20 and (r->>'ganadas')::int = 20, 'panel '||r;
  assert not (admin_equipo('t1', false)->>'activo')::boolean, 'apaga'; assert equipo('t2', true) = '{"activo": false}', 'apagado al final';
  -- datos raros no rompen
  perform admin_equipo('t1', true);
  perform equipo('t2', true, null, '[{"t":"bolsa","live":"","en":5},{"t":"bolsa","live":"Z","en":"x"},{"t":"resultado","live":"Z","cantidad":"-1"},{}, 3]');
  perform equipo('t2', true, '{}', null);
end $$;
set role anon;
do $$ begin perform public._equipo_ajustar(); assert false, 'anon interno'; exception when insufficient_privilege then null; end $$;
do $$ begin perform 1 from public.equipo_bolsas; assert false, 'anon tabla'; exception when insufficient_privilege then null; end $$;
select public.equipo('t2') is not null anon_puede_llamar;
reset role;
\ir equipo_quitar.sql
select 'TODO BIEN' resultado;
