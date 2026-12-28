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
-- Se exige el 60 % de eso, porque se llama a los que están libres (probado con los registros reales: exigir más dejaba plata).
-- Con muchas bolsas sube (solo se llama a lo que de verdad vale la pena); con pocas baja (se llama a casi todo).
create or replace function public._equipo_costo() returns numeric language sql stable security definer set search_path to 'public'
as $$ select coalesce((select sum(valor) from public.equipo_resultados where ts > now() - interval '20 minutes')
  / nullif((select count(*) * 20 from public.equipo_celulares where visto > now() - interval '3 minutes'), 0), 0) $$;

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
--  p_hechos   [{t:'bolsa',live,tarjeta,en,hace,n} | {t:'vacio',live} | {t:'resultado',live,gano,moneda,cantidad,llamado}]
create or replace function public.equipo(p_token text, p_libre boolean default false, p_ocupado int[] default '{}', p_hechos jsonb default '[]')
returns jsonb language plpgsql security definer set search_path to 'public', 'extensions'
as $$
declare c public.cuentas; e jsonb; k text; v_abre timestamptz; niv int; tope int; global numeric; costo numeric; b record; v_ir jsonb;
  v_cant numeric; v_n int; v_id bigint; v_control boolean; m_cel int; m_liv int; m_bol int;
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
        select id into v_id from public.equipo_bolsas where live = k and abs(extract(epoch from abre - v_abre)) < 6 order by id limit 1;
        if v_id is null then
          insert into public.equipo_bolsas (live, nombre, tarjeta, abre, cuantas)
            values (k, left(e->>'live', 80), left(nullif(e->>'tarjeta', ''), 80), v_abre, v_n) returning id into v_id;
        else
          update public.equipo_bolsas set cuantas = greatest(cuantas, v_n), visto = now(), tarjeta = coalesce(left(nullif(e->>'tarjeta', ''), 80), tarjeta) where id = v_id;
        end if;
        if not exists (select 1 from public.equipo_idas where cuenta_id = c.id and live = k and abs(extract(epoch from abre - v_abre)) < 15) then
          insert into public.equipo_idas (cuenta_id, live, abre, llamado, aviso, cuantas, lives, bolsas, celulares)
            values (c.id, k, v_abre, false, extract(epoch from v_abre - now()), v_n, m_liv, m_bol, m_cel);
        end if;
        delete from public.equipo_vacios where live = k;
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

  if p_libre and tope > 0 then
    costo := public._equipo_costo();
    global := coalesce((select avg(valor) from public.equipo_resultados where ts > now() - interval '3 days' having count(*) >= 30), 180);
    -- Va al live donde un celular MÁS deja lo máximo en este momento:
    --   lo que suele dejar ese live  x  cuántas bolsas hay para recoger en esa ida  x  0,92 por cada celular que ya va.
    -- (0,92 medido con los datos del 24 al 27 de diciembre.) Con bolsas en muchos lives se reparten solos;
    -- con muchas bolsas en un solo live, ese live pesa más y llama a más.
    select q.live, q.nombre, q.tarjeta, q.abre, q.cuantas, l.van, m.media * z.peso * power(0.92, l.van) esperado into b
    from public.equipo_bolsas q
    cross join lateral (select (coalesce(sum(r.valor), 0) + 5 * global) / (count(*) + 5) media from public.equipo_resultados r
      where r.live = q.live and r.ts > now() - interval '3 days') m
    -- juntas: las que abren en el minuto siguiente. Las que muestra el ícono sin hora conocida valen la mitad.
    cross join lateral (select count(*) juntas, count(*) + 0.5 * greatest(0, max(z.cuantas) - (select count(*) from public.equipo_bolsas w
        where w.live = q.live and w.abre > now())) peso
      from public.equipo_bolsas z where z.live = q.live and z.abre between q.abre and q.abre + interval '60 seconds') z
    cross join lateral (select count(*) van, count(*) filter (where l.llamado) llamados from public.equipo_idas l
      where not l.control and l.live = q.live and abs(extract(epoch from l.abre - q.abre)) < 15) l
    where q.abre between now() + interval '45 seconds' and now() + interval '5 minutes'
      and l.llamados < tope * z.peso
      and m.media * z.peso * power(0.92, l.van) > costo * 0.6
      and not exists (select 1 from public.equipo_idas y where y.cuenta_id = c.id and abs(extract(epoch from y.abre - q.abre)) < 50)
      and not exists (select 1 from unnest(coalesce(p_ocupado, '{}')) o where abs(extract(epoch from q.abre - now()) - o) < 50)
    order by m.media * z.peso * power(0.92, l.van) desc, q.abre limit 1;
    if found then
      -- Para comparar más adelante: con equipo_control = 0.1, 1 de cada 10 no se llama a propósito. Arranca en 0 (se llama siempre).
      v_control := random() < coalesce((select valor::numeric from public.config where clave = 'equipo_control'), 0);
      insert into public.equipo_idas (cuenta_id, live, abre, llamado, control, aviso, van, cuantas, lives, bolsas, celulares, nivel, esperado)
        values (c.id, b.live, b.abre, not v_control, v_control, extract(epoch from b.abre - now()), b.van, b.cuantas, m_liv, m_bol, m_cel, niv, b.esperado);
      if not v_control then v_ir := jsonb_build_object('live', b.nombre, 'tarjeta', b.tarjeta, 'en', floor(extract(epoch from b.abre - now()))::int); end if;
    end if;
  end if;

  return jsonb_build_object('activo', true, 'ir', v_ir,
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

revoke execute on function public._live(text), public._equipo_costo(), public._equipo_ajustar() from public, anon, authenticated;
grant execute on function public.equipo(text, boolean, int[], jsonb), public.admin_equipo(text, boolean) to anon, authenticated;
commit;
