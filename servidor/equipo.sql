-- Celulares en equipo: los celulares se avisan entre ellos dónde hay bolsas.
-- Solo agrega tablas y funciones NUEVAS. No cambia ninguna de las que usan las versiones publicadas.
-- Arranca APAGADO: se prende desde el panel del administrador, en Modo.
-- Para quitarlo por completo: servidor/equipo_quitar.sql
begin;

-- Una fila por bolsa: un live puede tener varias a la vez, cada una con su hora.
create table if not exists public.equipo_bolsas (
  id bigint generated always as identity primary key,
  live text not null,               -- nombre en minúsculas y sin espacios
  nombre text not null,             -- como sale dentro del live
  tarjeta text,                     -- como sale en la lista
  abre timestamptz not null,
  cuantas int not null default 1,   -- el número que muestra el ícono del live
  visto timestamptz not null default now()
);
create index if not exists equipo_bolsas_live on public.equipo_bolsas (live, abre);
-- Quién va a cada bolsa: porque la vio (llamado = false) o porque se le llamó (true).
-- Una llamada sin resultado cuenta como perdida para el ajuste.
create table if not exists public.equipo_idas (
  id bigint generated always as identity primary key,
  ts timestamptz not null default now(),
  cuenta_id uuid not null references public.cuentas(id) on delete cascade,
  live text not null,
  abre timestamptz not null,
  llamado boolean not null,
  -- Para aprender después: en qué situación se decidió y cuánto dejó.
  control boolean not null default false,   -- se le habría llamado, pero se dejó por su cuenta para poder comparar
  aviso smallint, van smallint, cuantas smallint, lives smallint, bolsas smallint, celulares smallint, nivel smallint, esperado int,
  premios smallint not null default 0, perdidas smallint not null default 0, valor numeric not null default 0
);
-- 0.23: el equipo le dijo a este celular que dejara esta bolsa, porque chocaba con otra que tenía menos gente.
alter table public.equipo_idas add column if not exists dejada boolean not null default false;
-- 0.23: el celular avisó que no pudo entrar a ese live. Se anota también como dejada, para que vaya otro en su lugar.
alter table public.equipo_idas add column if not exists fallo boolean not null default false;
-- 0.24: se supo por el anuncio "NOMBRE envió Monedas de la Suerte" dentro de otro live. La hora es aproximada (unos 2 s) hasta que
-- alguien entra y lee el contador, y no prueba que ese celular vea el live en su lista ni que le abra.
alter table public.equipo_idas add column if not exists anuncio boolean not null default false;
alter table public.equipo_bolsas add column if not exists anuncio boolean not null default false;
create index if not exists equipo_idas_abre on public.equipo_idas (abre);
create index if not exists equipo_idas_cuenta on public.equipo_idas (cuenta_id, abre);
-- Última vez que habló cada celular: para saber cuántos hay trabajando en este momento.
create table if not exists public.equipo_celulares (
  cuenta_id uuid primary key references public.cuentas(id) on delete cascade,
  visto timestamptz not null default now()
);
create table if not exists public.equipo_resultados (
  id bigint generated always as identity primary key,
  ts timestamptz not null default now(),
  cuenta_id uuid not null references public.cuentas(id) on delete cascade,
  live text not null,
  gano boolean not null,
  valor numeric not null default 0,  -- en monedas (los BC se pasan a monedas)
  llamado boolean not null default false
);
create index if not exists equipo_resultados_ts on public.equipo_resultados (ts);
create index if not exists equipo_resultados_live on public.equipo_resultados (live, ts);
create table if not exists public.equipo_vacios (
  ts timestamptz not null default now(),
  cuenta_id uuid not null references public.cuentas(id) on delete cascade,
  live text not null
);
create index if not exists equipo_vacios_live on public.equipo_vacios (live, ts);
alter table public.equipo_bolsas enable row level security;
alter table public.equipo_idas enable row level security;
alter table public.equipo_celulares enable row level security;
alter table public.equipo_resultados enable row level security;
alter table public.equipo_vacios enable row level security;
revoke all on public.equipo_bolsas, public.equipo_idas, public.equipo_celulares, public.equipo_resultados, public.equipo_vacios from anon, authenticated;

insert into public.config (clave, valor) values ('equipo', 'off'), ('equipo_nivel', '2'), ('equipo_control', '0') on conflict (clave) do nothing;

create or replace function public._live(p text) returns text language sql immutable set search_path to 'public'
as $$ select left(lower(regexp_replace(coalesce(p, ''), '\s+', '', 'g')), 80) $$;

-- Monedas que gana un celular por minuto en los últimos 20 minutos: es lo que cuesta mandarlo a otro lado.
-- Para llamar se exige el 30 % de eso, porque se llama a los que están libres (probado con los registros reales: exigir más dejaba plata).
-- Con muchas bolsas sube (solo se llama a lo que de verdad vale la pena); con pocas baja (se llama a casi todo).
create or replace function public._equipo_costo() returns numeric language sql stable security definer set search_path to 'public'
as $$ select coalesce((select sum(valor) from public.equipo_resultados where ts > now() - interval '20 minutes')
  / nullif((select count(*) * 20 from public.equipo_celulares where visto > now() - interval '3 minutes'), 0), 0) $$;

-- Qué tan seguido un celular alcanza la SEGUNDA de dos bolsas de lives distintos, según los segundos que hay entre una y otra.
-- Con la 0.23 se llega mucho más: de 10 a 15 s alcanzaba el 65 % y ahora el 92 % (30 de diciembre, 486 casos). Como son pocas horas,
-- estos números van a medio camino entre lo que se sabía de la 0.22 (1.700 casos) y lo nuevo.
create or replace function public._equipo_llega(hueco numeric) returns numeric language sql immutable set search_path to 'public'
as $$ select case when hueco is null or hueco >= 30 then 0.93 when hueco >= 25 then 0.91 when hueco >= 20 then 0.82
  when hueco >= 10 then 0.78 when hueco >= 5 then 0.52 else 0.38 end $$;

-- Cuántos celulares se espera que de verdad lleguen a una bolsa. El que viene de otra pocos segundos antes cuenta solo en parte.
create or replace function public._equipo_van(p_live text, p_abre timestamptz, p_menos uuid default null) returns numeric
language sql stable security definer set search_path to 'public'
as $$ select coalesce(sum(public._equipo_llega(extract(epoch from l.abre - (select max(y.abre) from public.equipo_idas y
      where y.cuenta_id = l.cuenta_id and y.live <> l.live and not y.control and not y.dejada
        and y.abre >= l.abre - interval '35 seconds' and y.abre < l.abre)))), 0) / 0.93
  from public.equipo_idas l where l.live = p_live and l.abre between p_abre - interval '15 seconds' and p_abre + interval '15 seconds'
    and not l.control and not l.dejada and l.cuenta_id is distinct from p_menos $$;

-- Lo que suele dejar una bolsa de ese live a cada celular que va (últimos 3 días).
create or replace function public._equipo_media(p_live text, p_global numeric) returns numeric
language sql stable security definer set search_path to 'public'
as $$ select (coalesce(sum(r.valor), 0) + 5 * p_global) / (count(*) + 5) from public.equipo_resultados r
  where r.live = p_live and r.ts > now() - interval '3 days' $$;

-- Freno automático, cada 10 minutos, mirando la última media hora. Nivel = a cuántos se llama por cada BOLSA
-- (un live con 3 bolsas recibe hasta el triple): 0 ninguno, 1 hasta 2, 2 hasta 4, 3 todos los que convengan.
-- Compara lo que deja cada llamada con lo que ese celular gana en un minuto por su cuenta.
-- Así no confunde "el sistema va mal" con "a esta hora hay pocas bolsas".
create or replace function public._equipo_ajustar() returns void language plpgsql security definer set search_path to 'public'
as $$
declare niv int; desde timestamptz; n int; rinde numeric; costo numeric; nuevo int;
begin
  select valor::int, cambiado into niv, desde from public.config where clave = 'equipo_nivel' for update;
  if desde > now() - interval '10 minutes' then return; end if;
  select count(*) into n from public.equipo_idas where llamado and abre between now() - interval '30 minutes' and now() - interval '30 seconds';
  select coalesce(sum(valor), 0) / nullif(n, 0) into rinde from public.equipo_resultados where llamado and ts > now() - interval '30 minutes';
  costo := public._equipo_costo(); nuevo := niv;
  if niv = 0 then
    if desde < now() - interval '1 hour' then nuevo := 1; end if;       -- volver a probar con pocos
  elsif n >= 8 then
    if rinde < costo * 0.6 then nuevo := niv - 1;
    elsif rinde > costo * 0.9 then nuevo := least(3, niv + 1); end if;
  end if;
  if nuevo <> niv or niv > 0 then
    update public.config set valor = nuevo::text, cambiado = now() where clave = 'equipo_nivel';
  end if;
  delete from public.equipo_bolsas where abre < now() - interval '10 minutes';
  delete from public.equipo_vacios where ts < now() - interval '10 minutes';
  delete from public.equipo_idas where abre < now() - interval '30 days';       -- unas 4.000 filas al día, poco peso
  delete from public.equipo_resultados where ts < now() - interval '30 days';
end $$;

-- Lo llama cada celular. Manda lo que acaba de ver y recibe a dónde ir. Con el sistema apagado no guarda nada.
--  p_libre    puede aceptar una llamada
--  p_ocupado  segundos que faltan para las bolsas que ya tiene en su agenda
--  p_hechos   [{t:'bolsa',live,tarjeta,en,hace,n,anuncio} | {t:'vacio',live} | {t:'nopude',live} | {t:'resultado',live,gano,moneda,cantidad,llamado}
--              | {t:'puede',soltar:true}  el celular entiende "soltar" (0.23 en adelante; a los demás no se les pide)]
create or replace function public.equipo(p_token text, p_libre boolean default false, p_ocupado int[] default '{}', p_hechos jsonb default '[]')
returns jsonb language plpgsql security definer set search_path to 'public', 'extensions'
as $$
declare c public.cuentas; e jsonb; k text; v_abre timestamptz; niv int; tope int; global numeric; costo numeric; b record; v_ir jsonb;
  v_cant numeric; v_n int; v_id bigint; v_control boolean; m_cel int; m_liv int; m_bol int;
  a record; v_soltar jsonb := '[]'; v_ciegos text[]; v_prueba timestamptz; v_fallas int; v_puede numeric := 1; v_an boolean;
begin
  c := public._cuenta_por_token(p_token);
  if c.id is null then raise exception 'Sesión inválida'; end if;
  if coalesce((select valor from public.config where clave = 'equipo'), 'off') <> 'on' then return jsonb_build_object('activo', false); end if;

  insert into public.equipo_celulares as x (cuenta_id, visto) values (c.id, now()) on conflict (cuenta_id) do update set visto = now();
  perform pg_advisory_xact_lock(hashtext('equipo_reparto'));      -- de a uno: que dos celulares no tomen el mismo puesto

  -- La foto del momento: cuántos celulares trabajan, en cuántos lives hay bolsa y cuántas bolsas son.
  select count(*) into m_cel from public.equipo_celulares where visto > now() - interval '3 minutes';
  select count(*), coalesce(sum(greatest(x.n, x.m)), 0) into m_liv, m_bol
    from (select count(*) n, max(cuantas) m from public.equipo_bolsas where abre > now() group by live) x;

  if jsonb_typeof(p_hechos) = 'array' then
    for e in select value from jsonb_array_elements(p_hechos) limit 30 loop
      k := public._live(e->>'live');
      if k = '' then continue; end if;
      if e->>'t' = 'bolsa' and (e->>'en') ~ '^\d{1,4}$' then
        v_abre := now() + make_interval(secs => (e->>'en')::int - least(60, case when (e->>'hace') ~ '^\d{1,4}$' then (e->>'hace')::int else 0 end));
        v_n := case when (e->>'n') ~ '^\d{1,2}$' then greatest(1, least(20, (e->>'n')::int)) else 1 end;
        v_an := coalesce(e->>'anuncio' = 'true', false);
        -- Si una de las dos horas viene de un anuncio se aceptan 12 s de diferencia, y manda la que se leyó del contador.
        select id into v_id from public.equipo_bolsas where live = k and abs(extract(epoch from abre - v_abre)) < (case when v_an or anuncio then 12 else 6 end)
          order by abs(extract(epoch from abre - v_abre)), id limit 1;
        if v_id is null then
          insert into public.equipo_bolsas (live, nombre, tarjeta, abre, cuantas, anuncio)
            values (k, left(e->>'live', 80), left(nullif(e->>'tarjeta', ''), 80), v_abre, v_n, v_an) returning id into v_id;
        elsif not v_an then
          update public.equipo_bolsas set cuantas = greatest(cuantas, v_n), visto = now(), tarjeta = coalesce(left(nullif(e->>'tarjeta', ''), 80), tarjeta),
            abre = case when anuncio then v_abre else abre end, nombre = case when anuncio then left(e->>'live', 80) else nombre end, anuncio = false where id = v_id;
          update public.equipo_idas set anuncio = false, abre = v_abre where cuenta_id = c.id and live = k and anuncio
            and abre between v_abre - interval '15 seconds' and v_abre + interval '15 seconds';
        end if;
        if not exists (select 1 from public.equipo_idas where cuenta_id = c.id and live = k
            and abre between v_abre - interval '15 seconds' and v_abre + interval '15 seconds') then
          insert into public.equipo_idas (cuenta_id, live, abre, llamado, aviso, cuantas, lives, bolsas, celulares, anuncio)
            values (c.id, k, v_abre, false, extract(epoch from v_abre - now()), v_n, m_liv, m_bol, m_cel, v_an);
        end if;
        delete from public.equipo_vacios where live = k;
      elsif e->>'t' = 'nopude' then
        update public.equipo_idas set dejada = true, fallo = true where cuenta_id = c.id and live = k and premios + perdidas = 0
          and abre between now() - interval '15 seconds' and now() + interval '70 seconds';
      elsif e->>'t' = 'vacio' then
        insert into public.equipo_vacios (cuenta_id, live) values (c.id, k);
      elsif e->>'t' = 'resultado' then
        v_cant := case when (e->>'cantidad') ~ '^\d{1,8}(\.\d{1,6})?$' then (e->>'cantidad')::numeric else 0 end;
        -- 1 BC = 0,0311 USD (dato de TADO), unas 369 monedas con el dólar del 28-dic-2026.
        insert into public.equipo_resultados (cuenta_id, live, gano, valor, llamado)
          values (c.id, k, coalesce(e->>'gano' = 'true', false), v_cant * case when e->>'moneda' = 'bc' then 369 else 1 end,
                  coalesce(e->>'llamado' = 'true', false));
        update public.equipo_idas set premios = premios + (case when e->>'gano' = 'true' then 1 else 0 end),
            perdidas = perdidas + (case when e->>'gano' = 'true' then 0 else 1 end), valor = valor + v_cant * case when e->>'moneda' = 'bc' then 369 else 1 end
          where id = (select i.id from public.equipo_idas i where i.cuenta_id = c.id and i.live = k
            and i.abre between now() - interval '2 minutes' and now() + interval '10 seconds' order by i.abre desc limit 1);
        delete from public.equipo_vacios where live = k;
      end if;
    end loop;
  end if;

  if (select cambiado from public.config where clave = 'equipo_nivel') < now() - interval '10 minutes'
     and pg_try_advisory_xact_lock(hashtext('equipo_ajuste')) then perform public._equipo_ajustar(); end if;
  niv := coalesce((select valor::int from public.config where clave = 'equipo_nivel'), 2);
  tope := (array[0, 2, 4, 1000])[niv + 1];

  global := coalesce((select avg(valor) from public.equipo_resultados where ts > now() - interval '3 days' having count(*) >= 30), 180);

  -- Choques: este celular tiene dos bolsas de lives distintos que abren casi a la vez. Antes TODOS iban primero a la misma y la otra
  -- se perdía (85 % de las idas que no llegaron). Se le pide soltar la primera si ganaría más yendo solo a la segunda,
  -- o si a la segunda no va casi nadie y la primera ya tiene gente. Se decide antes de que salga para allá.
  if niv > 0 and exists (select 1 from jsonb_array_elements(case when jsonb_typeof(p_hechos) = 'array' then p_hechos else '[]' end) h
      where h.value->>'t' = 'puede' and h.value->>'soltar' = 'true') then
    for a in
      select x.id, x.live, x.abre, y.live live2, y.abre abre2, extract(epoch from y.abre - x.abre) hueco from public.equipo_idas x
      cross join lateral (select z.live, z.abre from public.equipo_idas z where z.cuenta_id = c.id and z.live <> x.live and not z.control and not z.dejada
        and z.abre >= x.abre and z.abre < x.abre + interval '25 seconds' and z.id <> x.id order by z.abre limit 1) y
      where x.cuenta_id = c.id and not x.control and not x.dejada
        and x.abre between now() + interval '42 seconds' and now() + interval '110 seconds' order by x.abre limit 1
    loop
      declare v1 numeric := public._equipo_van(a.live, a.abre, c.id); v2 numeric := public._equipo_van(a.live2, a.abre2, c.id);
        -- Los que van directo a la segunda, sin pasar antes por otra. Cuando no hay ninguno suelen fallarla todos a la vez,
        -- así que con menos de 10 s entre las dos se aparta uno para ella (uno sin otra bolsa en los 12 s de antes. Con 25 s,
        -- tres bolsas seguidas de tres lives dejaban la última sola: a nadie se le podía apartar).
        fijos int := (select count(*) from public.equipo_idas l where l.live = a.live2 and l.abre between a.abre2 - interval '15 seconds' and a.abre2 + interval '15 seconds'
          and not l.control and not l.dejada and l.cuenta_id <> c.id and not exists (select 1 from public.equipo_idas y where y.cuenta_id = l.cuenta_id and y.live <> l.live
            and not y.control and not y.dejada and y.abre >= l.abre - interval '12 seconds' and y.abre < l.abre)); begin
        if (v2 < 2 and v1 >= 3) or (fijos < 1 and v1 >= 3 and a.hueco < 10 and not exists (select 1 from public.equipo_idas y where y.cuenta_id = c.id and y.id <> a.id
              and y.live <> a.live2 and not y.control and not y.dejada and y.abre >= a.abre2 - interval '12 seconds' and y.abre < a.abre2)) or public._equipo_media(a.live2, global) * power(0.96, v2) * (0.93 - public._equipo_llega(a.hueco))
            > public._equipo_media(a.live, global) * power(0.96, v1) * 0.8 then
          update public.equipo_idas set dejada = true where id = a.id;
          v_soltar := v_soltar || jsonb_build_object('live', coalesce((select q.nombre from public.equipo_bolsas q where q.live = a.live order by q.id desc limit 1), a.live),
            'en', floor(extract(epoch from a.abre - now()))::int);
        end if;
      end;
    end loop;
  end if;

  if p_libre and tope > 0 then
    costo := public._equipo_costo();
    -- Lives que este celular no ve en su lista: lo llamaron 2 veces o más, no llegó, y nunca entró por su cuenta ni sacó resultado.
    -- Medido el 29 y 30 de diciembre: en esos llega 1 de cada 10. Se le manda a otra bolsa; se levanta apenas entre una vez.
    select coalesce(array_agg(x.live), '{}') into v_ciegos from (
      select i.live from public.equipo_idas i where i.cuenta_id = c.id and not i.control and (not i.dejada or i.fallo) and i.abre between now() - interval '3 days' and now() + interval '5 minutes'
      group by i.live having bool_and((i.llamado or i.anuncio) and i.premios + i.perdidas = 0)
        and count(*) filter (where i.abre between now() - interval '12 hours' and now() - interval '30 seconds') >= 2) x;
    -- ¿Este celular está atascado (no le abre ningún live)? Llamadas seguidas sin llegar desde la última vez que se supo que entró a uno.
    -- Con 5 o más llega 1 de cada 10: se le prueba con una llamada cada 5 minutos, para que no ocupe el puesto de otro.
    select max(greatest(case when not i.llamado and not i.anuncio then i.ts end, case when i.premios + i.perdidas > 0 then least(i.abre, now()) end)) into v_prueba
      from public.equipo_idas i where i.cuenta_id = c.id and not i.control and i.abre > now() - interval '3 hours';
    select count(*) into v_fallas from public.equipo_idas i where i.cuenta_id = c.id and ((i.llamado or i.anuncio) and not i.dejada or i.fallo) and i.premios + i.perdidas = 0
      and i.abre > greatest(v_prueba, now() - interval '3 hours') and i.abre < now() - interval '30 seconds';
    v_puede := case when v_fallas >= 5 then (case when exists (select 1 from public.equipo_idas i where i.cuenta_id = c.id and i.llamado
        and i.abre > now() - interval '10 minutes' and i.ts > now() - interval '5 minutes') then 0 else 0.3 end) when v_fallas >= 3 then 0.45 else 1 end;
    -- Va al live donde un celular MÁS deja lo máximo en este momento:
    --   lo que suele dejar ese live  x  cuántas bolsas hay para recoger en esa ida  x  0,96 por cada celular que ya va (medido: cada uno más le baja 3,5 %)
    --   x  qué tan probable es que alcance a llegar sin perder las que ya tiene cerca.
    -- Antes, con otra bolsa a menos de 50 s no se le llamaba. Desde 8 s de diferencia muchas veces alcanza a las dos.
    -- Con menos de 8 s solo se le llama si a esa bolsa no va casi nadie.
    select q.live, q.nombre, q.tarjeta, q.abre, q.cuantas, l.van, m.media * z.peso * power(0.96, l.van) * p.llega esperado into b
    from public.equipo_bolsas q
    cross join lateral (select public._equipo_media(q.live, global) media) m
    -- juntas: las que abren en el minuto siguiente. Las que muestra el ícono sin hora conocida valen la mitad.
    cross join lateral (select count(*) + 0.5 * greatest(0, max(z.cuantas) - (select count(*) from public.equipo_bolsas w
        where w.live = q.live and w.abre > now())) peso
      from public.equipo_bolsas z where z.live = q.live and z.abre between q.abre and q.abre + interval '60 seconds') z
    cross join lateral (select public._equipo_van(q.live, q.abre) van, (select count(*) from public.equipo_idas i where i.llamado and not i.dejada
      and i.live = q.live and i.abre between q.abre - interval '15 seconds' and q.abre + interval '15 seconds') llamados) l
    cross join lateral (select min(q.abre - o.t) filter (where o.t <= q.abre) antes, min(o.t - q.abre) filter (where o.t > q.abre) despues from (
        select y.abre t from public.equipo_idas y where y.cuenta_id = c.id and not y.control and not y.dejada
          and y.abre between q.abre - interval '35 seconds' and q.abre + interval '35 seconds'
        union all select now() + make_interval(secs => u) from unnest(coalesce(p_ocupado, '{}')) u where abs(extract(epoch from q.abre - now()) - u) < 35) o) o
    cross join lateral (select least(coalesce(extract(epoch from o.antes), 99), coalesce(extract(epoch from o.despues), 99)) cerca) k2
    cross join lateral (select case when k2.cerca < 8 then case when l.van < 2 then 0.35 else 0 end
      else (public._equipo_llega(extract(epoch from o.antes)) - (0.93 - public._equipo_llega(extract(epoch from o.despues)))) / 0.93 end * v_puede llega) p
    where q.abre between now() + interval '32 seconds' and now() + interval '5 minutes'
      and l.llamados < tope * z.peso and p.llega > 0.2 * v_puede and v_puede > 0 and q.live <> all (v_ciegos)
      and (m.media * z.peso * power(0.96, l.van) * p.llega > costo * 0.3 or l.van < 2)      -- que ninguna bolsa conocida se quede sola
      and not exists (select 1 from public.equipo_idas y where y.cuenta_id = c.id and y.live = q.live
        and y.abre between q.abre - interval '15 seconds' and q.abre + interval '15 seconds')
    order by (l.van < 2) desc, m.media * z.peso * power(0.96, l.van) * p.llega desc, q.abre limit 1;
    if found then
      -- Para comparar más adelante: con equipo_control = 0.1, 1 de cada 10 no se llama a propósito. Arranca en 0 (se llama siempre).
      v_control := random() < coalesce((select valor::numeric from public.config where clave = 'equipo_control'), 0);
      insert into public.equipo_idas (cuenta_id, live, abre, llamado, control, aviso, van, cuantas, lives, bolsas, celulares, nivel, esperado)
        values (c.id, b.live, b.abre, not v_control, v_control, extract(epoch from b.abre - now()), b.van, b.cuantas, m_liv, m_bol, m_cel, niv, b.esperado);
      if not v_control then v_ir := jsonb_build_object('live', b.nombre, 'tarjeta', coalesce(b.tarjeta, b.nombre), 'en', floor(extract(epoch from b.abre - now()))::int); end if;
    end if;
  end if;

  return jsonb_build_object('activo', true, 'ir', v_ir, 'soltar', v_soltar,
    -- Lives que otros celulares encontraron vacíos 3 veces o más en 2 minutos y donde nadie ha visto bolsa después.
    'vacios', coalesce((select jsonb_agg(jsonb_build_object('live', x.live, 's', x.s)) from (
      select live, ceil(120 - extract(epoch from now() - max(ts)))::int s from public.equipo_vacios
      where ts > now() - interval '2 minutes' and cuenta_id <> c.id group by live having count(*) >= 3 limit 40) x), '[]'::jsonb));
end $$;

-- Botón del panel. Con p_activo nulo solo consulta.
create or replace function public.admin_equipo(p_token text, p_activo boolean default null)
returns jsonb language plpgsql security definer set search_path to 'public', 'extensions'
as $$
begin
  if not public._es_admin(p_token) then raise exception 'Solo el administrador'; end if;
  if p_activo is not null then
    if p_activo and (select valor from public.config where clave = 'equipo') <> 'on' then
      -- El "where" es obligatorio: Supabase rechaza un delete sin él cuando llama la app.
      delete from public.equipo_bolsas where true; delete from public.equipo_vacios where true;
      update public.config set valor = '2', cambiado = now() where clave = 'equipo_nivel';
    end if;
    update public.config set valor = case when p_activo then 'on' else 'off' end, cambiado = now() where clave = 'equipo';
  end if;
  return (select jsonb_build_object('activo', valor = 'on', 'cambiado', cambiado,
      'nivel', (select valor::int from public.config where clave = 'equipo_nivel'),
      -- Lo que se sabe en este momento, para mostrarlo en el panel.
      'celulares', (select count(*) from public.equipo_celulares where visto > now() - interval '3 minutes'),
      'lives', (select count(distinct live) from public.equipo_bolsas where abre > now()),
      'bolsas', (select coalesce(sum(greatest(x.n, x.m)), 0) from (select count(*) n, max(cuantas) m from public.equipo_bolsas where abre > now() group by live) x),
      'llamadas', (select count(*) from public.equipo_idas where llamado and abre between now() - interval '24 hours' and now()),
      'ganadas', (select count(*) from public.equipo_resultados where llamado and gano and ts > now() - interval '24 hours'))
    from public.config where clave = 'equipo');
end $$;

revoke execute on function public._live(text), public._equipo_llega(numeric), public._equipo_van(text, timestamptz, uuid), public._equipo_media(text, numeric), public._equipo_costo(), public._equipo_ajustar() from public, anon, authenticated;
grant execute on function public.equipo(text, boolean, int[], jsonb), public.admin_equipo(text, boolean) to anon, authenticated;
commit;
