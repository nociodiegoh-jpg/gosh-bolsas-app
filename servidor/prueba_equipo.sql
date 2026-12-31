-- Prueba en una base local y vacía (nunca en la de verdad):
--   PGOPTIONS='-c session_preload_libraries=safeupdate' psql -v ON_ERROR_STOP=1 -f servidor/prueba_equipo.sql
-- safeupdate (github.com/eradman/pg-safeupdate) es la protección que Supabase pone a lo que llama la app:
-- rechaza todo DELETE o UPDATE sin WHERE. Sin ella la prueba pasa aunque la app falle.
do $$ begin assert current_setting('safeupdate.enabled', true) = 'on', 'falta cargar safeupdate'; end $$;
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
  update config set valor='0' where clave='equipo_control';
  -- aviso y llamada; quien avisó no se llama a sí mismo
  r := equipo('t2', true, '{}', '[{"t":"bolsa","live":"Dora In","tarjeta":"Dora","en":150,"hace":2}]'); assert r->>'ir' is null, 'propio';
  r := equipo('t3', true); assert r->'ir'->>'live' = 'Dora In' and (r->'ir'->>'en')::int between 145 and 148, 'llama '||r;
  r := equipo('t3', true); assert r->>'ir' is null, 'dos veces';
  r := equipo('t4', true, '{150}'); assert r->>'ir' is null, 'choca con su agenda';
  r := equipo('t4', false); assert r->>'ir' is null, 'ocupado';
  -- nivel 2: hasta 4 llamados
  for i in 4..9 loop perform equipo('t'||i, true); end loop;
  select count(*) into n from equipo_idas where llamado; assert n = 4, 'tope nivel 2: '||n;
  -- dos bolsas a la vez: se reparten
  update config set valor='3' where clave='equipo_nivel'; delete from equipo_idas where true; delete from equipo_bolsas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"A","en":120},{"t":"bolsa","live":"B","en":125}]');
  for i in 2..9 loop perform equipo('t'||i, true); end loop;
  select count(*) filter (where live='a'), count(*) filter (where live='b') into a, z from equipo_idas where llamado; assert a = 4 and z = 4, 'reparto '||a||' '||z;
  -- muy tarde para llegar: no llama
  delete from equipo_bolsas where true; delete from equipo_idas where true; perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"C","en":30}]');
  assert equipo('t2', true)->>'ir' is null, 'tarde';
  -- un live con 4 bolsas y otro con 1 a la misma hora: el de 4 llama a más, y no se queda con todos
  update config set valor='3' where clave='equipo_nivel'; delete from equipo_bolsas where true; delete from equipo_idas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Muchas","en":120,"n":4},{"t":"bolsa","live":"Una","en":122,"n":1}]');
  for i in 2..10 loop perform equipo('t'||i, true); end loop;
  select count(*) filter (where live='muchas'), count(*) filter (where live='una') into a, z from equipo_idas where llamado;
  assert a > z and a + z = 9, 'muchas '||a||' una '||z;
  -- cuatro bolsas del mismo live con hora conocida cuentan como cuatro, sin repetir la que ya se sabía
  delete from equipo_bolsas where true; delete from equipo_idas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"M","en":100},{"t":"bolsa","live":"M","en":115},{"t":"bolsa","live":"M","en":130},{"t":"bolsa","live":"M","en":101}]');
  assert (admin_equipo('t1')->>'bolsas')::int = 3 and (admin_equipo('t1')->>'lives')::int = 1 and (admin_equipo('t1')->>'celulares')::int = 10, 'momento '||admin_equipo('t1');
  -- nivel 2 y un live con 3 bolsas: caben más de 4
  update config set valor='2' where clave='equipo_nivel'; for i in 2..10 loop perform equipo('t'||i, true); end loop;
  assert (select count(*) from equipo_idas where llamado) = 9, 'tope por bolsa'; delete from equipo_bolsas where true; delete from equipo_idas where true;
  -- vacíos: 3 avisos de otros, y se borran si alguien ve bolsa
  for i in 2..4 loop perform equipo('t'||i, false, '{}', '[{"t":"vacio","live":"Seco"}]'); end loop;
  assert equipo('t5')->'vacios'->0->>'live' = 'seco', 'vacio'; assert jsonb_array_length(equipo('t2')->'vacios') = 0, 'cuenta el propio';
  perform equipo('t2', false, '{}', '[{"t":"resultado","live":"Seco","gano":true,"moneda":"bc","cantidad":0.5}]');
  assert jsonb_array_length(equipo('t5')->'vacios') = 0, 'se borra'; assert (select valor from equipo_resultados limit 1) = 184.5, 'bc';
  -- ajuste: llamadas que rinden menos que trabajar solo -> baja; que rinden más -> sube; en 0 vuelve a probar
  delete from equipo_resultados where true; delete from equipo_idas where true;
  insert into equipo_resultados(cuenta_id,live,gano,valor) select id,'x',true,8000 from cuentas;
  insert into equipo_idas(cuenta_id,live,abre,llamado) select id,'x',now()-interval '5 minutes',true from cuentas, generate_series(1,2);
  update config set valor='2', cambiado=now()-interval '31 minutes' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='1', 'baja';
  perform equipo('t2'); assert (select valor from config where clave='equipo_nivel')='1', 'espera 10 min';
  insert into equipo_resultados(cuenta_id,live,gano,valor,llamado) select id,'x',true,2000,true from cuentas, generate_series(1,2);
  update config set cambiado=now()-interval '31 minutes' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='2', 'sube';
  update config set valor='0', cambiado=now()-interval '3 hours' where clave='equipo_nivel'; perform equipo('t2');
  assert (select valor from config where clave='equipo_nivel')='1', 'reintenta';
  r := admin_equipo('t1'); assert (r->>'llamadas')::int = 20 and (r->>'ganadas')::int = 20, 'panel '||r;
  assert not (admin_equipo('t1', false)->>'activo')::boolean, 'apaga'; assert equipo('t2', true) = '{"activo": false}', 'apagado al final';
  -- queda anotado en qué momento se decidió y cuánto dejó; los de control no reciben llamada
  perform admin_equipo('t1', true); delete from equipo_idas where true; delete from equipo_bolsas where true; update config set valor='1' where clave='equipo_control';
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Q","en":60,"n":2}]'); assert equipo('t2', true)->>'ir' is null, 'control';
  assert (select control and not llamado from equipo_idas where cuenta_id=(select id from cuentas where usuario='c2')), 'control anotado';
  update config set valor='0' where clave='equipo_control'; assert equipo('t3', true)->'ir'->>'live' = 'Q', 'control no ocupa puesto';
  update equipo_idas set abre = now() where true; perform equipo('t3', false, '{}', '[{"t":"resultado","live":"Q","gano":true,"moneda":"monedas","cantidad":70,"llamado":true}]');
  assert (select premios=1 and valor=70 and cuantas=2 and van=1 and lives=1 and bolsas=2 from equipo_idas where llamado), 'foto del momento';
  -- dos bolsas de lives distintos con pocos segundos entre una y otra: se reparten, y el que no entiende "soltar" sigue igual
  perform admin_equipo('t1', true); delete from equipo_idas where true; delete from equipo_bolsas where true; delete from equipo_resultados where true;
  for i in 1..8 loop perform equipo('t'||i, false, '{}', '[{"t":"bolsa","live":"Ya","en":80},{"t":"bolsa","live":"Casi","en":83}]'); end loop;
  assert jsonb_array_length(equipo('t1')->'soltar') = 0 and not exists (select 1 from equipo_idas where dejada), 'version vieja';
  a := 0; for i in 1..8 loop r := equipo('t'||i, false, '{80,83}', '[{"t":"puede","soltar":true}]'); a := a + jsonb_array_length(r->'soltar'); end loop;
  assert a between 1 and 4 and (select count(*) from equipo_idas where dejada and live = 'ya') = a, 'choque '||a;
  for i in 1..8 loop r := equipo('t'||i, true, '{}', '[{"t":"puede","soltar":true}]'); assert r->'ir'->>'live' is distinct from 'Ya', 'vuelve a llamar al que solto'; end loop;
  assert (select count(*) from equipo_idas where dejada) <= 4, 'sigue soltando';
  -- con 20 s entre las dos alcanza a ir a ambas casi siempre: no suelta
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  for i in 1..8 loop perform equipo('t'||i, false, '{}', '[{"t":"bolsa","live":"Ya","en":70},{"t":"bolsa","live":"Luego","en":90}]'); end loop;
  a := 0; for i in 1..8 loop a := a + jsonb_array_length(equipo('t'||i, false, '{}', '[{"t":"puede","soltar":true}]')->'soltar'); end loop; assert a = 0, 'suelta de mas '||a;
  -- tres bolsas seguidas de tres lives (visto el 30 de diciembre): a la última, que abre 1 s después de la segunda, no iba nadie directo
  delete from equipo_bolsas where true; delete from equipo_idas where true;
  for i in 1..8 loop perform equipo('t'||i, false, '{}', '[{"t":"bolsa","live":"K1","en":60},{"t":"bolsa","live":"K2","en":80},{"t":"bolsa","live":"K3","en":81}]'); end loop;
  for i in 1..8 loop perform equipo('t'||i, false, '{60,80,81}', '[{"t":"puede","soltar":true}]'); end loop;
  update equipo_idas set abre = abre - interval '15 seconds' where true; update equipo_bolsas set abre = abre - interval '15 seconds' where true;
  for i in 1..8 loop perform equipo('t'||i, false, '{45,65,66}', '[{"t":"puede","soltar":true}]'); end loop;
  update equipo_idas set abre = abre - interval '10 seconds' where true; update equipo_bolsas set abre = abre - interval '10 seconds' where true;
  for i in 1..8 loop perform equipo('t'||i, false, '{35,55,56}', '[{"t":"puede","soltar":true}]'); end loop;
  select count(*) filter (where live='k2'), count(*) filter (where live='k3') into a, z from equipo_idas where dejada; assert a between 1 and 4 and z = 0, 'tres seguidas '||a||' '||z;
  -- y al que ya tiene una bolsa se le llama a otra que abre 20 s después
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Una","en":100}]'); perform equipo('t2', false, '{}', '[{"t":"bolsa","live":"Dos","en":120}]');
  assert equipo('t1', true, '{100}')->'ir'->>'live' = 'Dos', 'segunda bolsa';
  -- una bolsa que casi nadie conoce llama aunque deje poco
  delete from equipo_idas where true; delete from equipo_bolsas where true; insert into equipo_resultados(cuenta_id,live,gano,valor) select id,'rico',true,9000 from cuentas, generate_series(1,4);
  insert into equipo_resultados(cuenta_id,live,gano,valor) select id,'pobre',true,1 from cuentas, generate_series(1,9);
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Pobre","en":120}]'); assert equipo('t2', true)->'ir'->>'live' = 'Pobre', 'nadie sola';
  assert equipo('t3', true)->>'ir' is null, 'pobre con gente';
  -- un live que este celular nunca ve: tras 2 llamadas fallidas no se le insiste, y sí se llama a otro
  delete from equipo_idas where true; delete from equipo_bolsas where true; delete from equipo_resultados where true;
  insert into equipo_idas(cuenta_id,live,abre,ts,llamado) select id,'nove',now()-g*interval '10 minutes',now()-g*interval '10 minutes',true from cuentas, generate_series(1,2) g where usuario='c2';
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"No Ve","en":120}]');
  assert equipo('t2', true)->>'ir' is null, 'insiste en un live que no ve'; assert equipo('t3', true)->'ir'->>'live' = 'No Ve', 'llama a otro';
  insert into equipo_idas(cuenta_id,live,abre,llamado) select id,'nove',now()-interval '40 minutes',false from cuentas where usuario='c2';
  assert equipo('t2', true)->'ir'->>'live' = 'No Ve', 'ya lo vio: se le llama';
  -- atascado: 5 llamadas seguidas sin llegar a ningún live; se prueba solo de vez en cuando, y se levanta al entrar a uno
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  insert into equipo_idas(cuenta_id,live,abre,ts,llamado) select id,'l'||g,now()-g*interval '2 minutes',now()-g*interval '2 minutes'-interval '100 seconds',true from cuentas, generate_series(1,5) g where usuario='c2';
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Nueva","en":120}]');
  assert equipo('t2', true)->>'ir' is null, 'llama a un atascado'; assert equipo('t3', true)->>'ir' is not null, 'los demas siguen';
  perform equipo('t2', false, '{}', '[{"t":"bolsa","live":"Otra","en":290}]'); assert equipo('t2', true, '{290}')->'ir'->>'live' = 'Nueva', 'se levanta';
  -- no pudo entrar: deja el puesto y no se le vuelve a mandar a esa bolsa
  update equipo_idas set abre = now() + interval '30 seconds' where live='nueva' and cuenta_id=(select id from cuentas where usuario='c2');
  perform equipo('t2', false, '{}', '[{"t":"nopude","live":"Nueva"}]');
  assert (select dejada and fallo from equipo_idas where live='nueva' and cuenta_id=(select id from cuentas where usuario='c2')), 'nopude';
  -- bolsa conocida por un anuncio: se llama a los demás; la hora leída del contador la corrige y no se duplica
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Anun Ciada","en":176,"n":1,"anuncio":true}]');
  assert equipo('t3', true)->'ir'->>'tarjeta' = 'Anun Ciada', 'anuncio llama'; assert equipo('t1', true)->>'ir' is null, 'anuncio propio';
  perform equipo('t4', false, '{}', '[{"t":"bolsa","live":"Anun Ciada","tarjeta":"Anun","en":168,"n":2}]');
  perform equipo('t5', false, '{}', '[{"t":"bolsa","live":"Anun Ciada","en":174,"n":1,"anuncio":true}]');
  assert (select count(*) = 1 and bool_and(not anuncio and tarjeta = 'Anun' and cuantas = 2 and abre = now() + interval '168 seconds') from equipo_bolsas), 'anuncio corregido';
  assert (select anuncio from equipo_idas where cuenta_id=(select id from cuentas where usuario='c1')), 'ida de anuncio';
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"Anun Ciada","en":168,"n":2}]');
  assert (select count(*) = 1 and bool_and(not anuncio) from equipo_idas where cuenta_id=(select id from cuentas where usuario='c1')), 'ida confirmada';
  -- dos bolsas leídas del contador con 8 s entre ellas siguen siendo dos
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"D","en":100},{"t":"bolsa","live":"D","en":108}]'); assert (select count(*) from equipo_bolsas) = 2, 'dos seguidas';
  -- un anuncio no levanta a un celular atascado ni a un live que nunca ve
  delete from equipo_idas where true; delete from equipo_bolsas where true;
  insert into equipo_idas(cuenta_id,live,abre,ts,llamado) select id,'nove',now()-g*interval '10 minutes',now()-g*interval '10 minutes',true from cuentas, generate_series(1,2) g where usuario='c2';
  insert into equipo_idas(cuenta_id,live,abre,llamado,anuncio) select id,'nove',now()-interval '40 minutes',false,true from cuentas where usuario='c2';
  perform equipo('t1', false, '{}', '[{"t":"bolsa","live":"No Ve","en":120}]'); assert equipo('t2', true)->>'ir' is null, 'anuncio levanta ciego';
  -- dos bolsas con 4 s de diferencia y todos en las dos: si la segunda es peleada se dividen; si es fácil se turnan (y solo se aparta uno)
  update config set valor='3' where clave='equipo_nivel'; delete from equipo_resultados where true;
  insert into equipo_resultados(cuenta_id,live,gano,valor,ts) select c.id, l, case when l='facil' then true else g%3=0 end, case when l='facil' then 67 when g%3=0 then 200 else 0 end, now()-g*interval '10 minutes'
    from cuentas c, generate_series(1,12) g, unnest(array['facil','dura1','dura2']) l where usuario<>'c10';
  for i in 1..2 loop
    delete from equipo_idas where true; delete from equipo_bolsas where true;
    for n in 2..10 loop perform equipo('t'||n, false, '{}', jsonb_build_array(jsonb_build_object('t','bolsa','live','Dura1','en',80), jsonb_build_object('t','bolsa','live',case i when 1 then 'Dura2' else 'Facil' end,'en',84))); end loop;
    for n in 2..10 loop perform equipo('t'||n, false, '{80,84}', '[{"t":"puede","soltar":true}]'); end loop;
    select count(*) filter (where dejada and live='dura1'), count(*) filter (where dejada and live<>'dura1') into a, z from equipo_idas;
    if i = 1 then assert a between 3 and 6 and z = 0, 'peleada se dividen '||a||' '||z; else assert a = 1 and z = 0, 'facil se turnan '||a||' '||z; end if;
  end loop;
  -- efectividad: solo el administrador; separa pico y resto, por bolsa disponible
  begin perform admin_efectividad('t2'); assert false, 'efectividad no admin'; exception when raise_exception then null; end;
  delete from equipo_idas where true; assert admin_efectividad('t1')->'horas_pico' is not null, 'efectividad vacía';
  insert into equipo_idas(cuenta_id,live,abre,llamado,premios,perdidas,valor) select c.id, 'l'||d||h||g, date_trunc('day', now() at time zone 'America/Bogota') at time zone 'America/Bogota' - d*interval '1 day' + h*interval '1 hour' + g*interval '3 minutes', false,
      (usuario='c2')::int, (usuario='c3')::int, case when usuario='c2' then 100 else 0 end
    from cuentas c, generate_series(1,5) d, unnest(array[10,20]) h, generate_series(1,15) g where usuario in ('c2','c3','c4') and (h=20 or g<=2);
  r := admin_efectividad('t1'); assert r->'horas_pico' = '[10, 20]' or r->'horas_pico' = '[20]', 'pico '||r;
  assert (r->'semana'->'pico'->>'bolsas')::int >= 75 and (r->'semana'->'pico'->>'con_premio') = (r->'semana'->'pico'->>'bolsas')
    and (r->'semana'->'pico'->>'puestos')::int = 3*(r->'semana'->'pico'->>'bolsas')::int and (r->'semana'->'pico'->>'llegaron')::int = 2*(r->'semana'->'pico'->>'bolsas')::int, 'efectividad '||r;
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
