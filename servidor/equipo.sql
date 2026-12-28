-- Celulares en equipo: los celulares se avisan entre ellos dónde hay bolsas.
-- Solo agrega tablas y funciones NUEVAS. No cambia ninguna de las que usan las versiones publicadas.
-- Arranca APAGADO: se prende desde el panel del administrador, en Modo.
-- Para quitarlo por completo: servidor/equipo_quitar.sql
begin;

create table if not exists public.equipo_bolsas (
  live text primary key,            -- nombre en minúsculas y sin espacios
  nombre text not null,             -- como sale dentro del live
  tarjeta text,                     -- como sale en la lista
  abre timestamptz not null,
  por uuid references public.cuentas(id) on delete set null
);
-- Quién fue llamado a qué bolsa. Si no hubo resultado, la ida cuenta como perdida para el ajuste.
create table if not exists public.equipo_llamadas (
  id bigint generated always as identity primary key,
  ts timestamptz not null default now(),
  cuenta_id uuid not null references public.cuentas(id) on delete cascade,
  live text not null,
  abre timestamptz not null
);
create index if not exists equipo_llamadas_abre on public.equipo_llamadas (abre);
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
alter table public.equipo_llamadas enable row level security;
alter table public.equipo_resultados enable row level security;
alter table public.equipo_vacios enable row level security;
revoke all on public.equipo_bolsas, public.equipo_llamadas, public.equipo_resultados, public.equipo_vacios from anon, authenticated;

insert into public.config (clave, valor) values ('equipo', 'off'), ('equipo_nivel', '2') on conflict (clave) do nothing;

create or replace function public._live(p text) returns text language sql immutable set search_path to 'public'
as $$ select left(lower(regexp_replace(coalesce(p, ''), '\s+', '', 'g')), 80) $$;

-- Monedas que gana un celular por minuto de trabajo en la última hora: es lo que cuesta mandarlo a otro lado.
create or replace function public._equipo_costo() returns numeric language sql stable security definer set search_path to 'public'
as $$ select coalesce((select sum(valor) from public.equipo_resultados where ts > now() - interval '1 hour')
  / nullif((select count(*) * 5 from public.actividad where b > now() - interval '1 hour'), 0), 0) $$;

-- Ajuste automático, cada 30 minutos. Nivel = cuántos celulares extra se llaman a cada bolsa:
-- 0 ninguno, 1 hasta 2, 2 hasta 4, 3 todos los que estén libres.
-- Compara lo que deja cada llamada con lo que ese celular habría ganado en ese minuto por su cuenta.
-- Así no confunde "el sistema va mal" con "a esta hora hay pocas bolsas".
create or replace function public._equipo_ajustar() returns void language plpgsql security definer set search_path to 'public'
as $$
declare niv int; desde timestamptz; n int; rinde numeric; costo numeric; nuevo int;
begin
  select valor::int, cambiado into niv, desde from public.config where clave = 'equipo_nivel' for update;
  if desde > now() - interval '30 minutes' then return; end if;
  select count(*) into n from public.equipo_llamadas where abre between now() - interval '1 hour' and now() - interval '30 seconds';
  select coalesce(sum(valor), 0) / nullif(n, 0) into rinde from public.equipo_resultados where llamado and ts > now() - interval '1 hour';
  costo := public._equipo_costo(); nuevo := niv;
  if niv = 0 then
    if desde < now() - interval '2 hours' then nuevo := 1; end if;       -- volver a probar con pocos
  elsif n >= 10 then
    if rinde < costo then nuevo := niv - 1;
    elsif rinde > costo * 1.5 then nuevo := least(3, niv + 1); end if;
  end if;
  if nuevo <> niv or niv > 0 then
    update public.config set valor = nuevo::text, cambiado = now() where clave = 'equipo_nivel';
  end if;
  delete from public.equipo_bolsas where abre < now() - interval '10 minutes';
  delete from public.equipo_vacios where ts < now() - interval '10 minutes';
  delete from public.equipo_llamadas where abre < now() - interval '2 days';
  delete from public.equipo_resultados where ts < now() - interval '3 days';
end $$;

-- Lo llama cada celular. Manda lo que acaba de ver y recibe a dónde ir. Con el sistema apagado no guarda nada.
--  p_libre    puede aceptar una llamada
--  p_ocupado  segundos que faltan para las bolsas que ya tiene en su agenda
--  p_hechos   [{t:'bolsa',live,tarjeta,en,hace} | {t:'vacio',live} | {t:'resultado',live,gano,moneda,cantidad,llamado}]
create or replace function public.equipo(p_token text, p_libre boolean default false, p_ocupado int[] default '{}', p_hechos jsonb default '[]')
returns jsonb language plpgsql security definer set search_path to 'public', 'extensions'
as $$
declare c public.cuentas; e jsonb; k text; v_abre timestamptz; niv int; tope int; global numeric; costo numeric; b record; v_ir jsonb;
  v_cant numeric;
begin
  c := public._cuenta_por_token(p_token);
  if c.id is null then raise exception 'Sesión inválida'; end if;
  if coalesce((select valor from public.config where clave = 'equipo'), 'off') <> 'on' then return jsonb_build_object('activo', false); end if;

  if jsonb_typeof(p_hechos) = 'array' then
    for e in select value from jsonb_array_elements(p_hechos) limit 30 loop
      k := public._live(e->>'live');
      if k = '' then continue; end if;
      if e->>'t' = 'bolsa' and (e->>'en') ~ '^\d{1,4}$' then
        v_abre := now() + make_interval(secs => (e->>'en')::int - least(60, case when (e->>'hace') ~ '^\d{1,4}$' then (e->>'hace')::int else 0 end));
        insert into public.equipo_bolsas as q (live, nombre, tarjeta, abre, por)
          values (k, left(e->>'live', 80), left(nullif(e->>'tarjeta', ''), 80), v_abre, c.id)
          on conflict (live) do update set nombre = excluded.nombre, tarjeta = coalesce(excluded.tarjeta, q.tarjeta), abre = excluded.abre, por = excluded.por
          where q.abre < now() or excluded.abre < q.abre - interval '5 seconds';   -- si ya se conoce una que abre antes, queda esa
        delete from public.equipo_vacios where live = k;
      elsif e->>'t' = 'vacio' then
        insert into public.equipo_vacios (cuenta_id, live) values (c.id, k);
      elsif e->>'t' = 'resultado' then
        v_cant := case when (e->>'cantidad') ~ '^\d{1,8}(\.\d{1,6})?$' then (e->>'cantidad')::numeric else 0 end;
        -- 1 BC = 0,0311 USD (dato de TADO), unas 369 monedas con el dólar del 28-dic-2026.
        insert into public.equipo_resultados (cuenta_id, live, gano, valor, llamado)
          values (c.id, k, coalesce(e->>'gano' = 'true', false), v_cant * case when e->>'moneda' = 'bc' then 369 else 1 end,
                  coalesce(e->>'llamado' = 'true', false));
        delete from public.equipo_vacios where live = k;
      end if;
    end loop;
  end if;

  if (select cambiado from public.config where clave = 'equipo_nivel') < now() - interval '30 minutes'
     and pg_try_advisory_xact_lock(hashtext('equipo_ajuste')) then perform public._equipo_ajustar(); end if;
  niv := coalesce((select valor::int from public.config where clave = 'equipo_nivel'), 2);
  tope := (array[0, 2, 4, 1000])[niv + 1];

  if p_libre and tope > 0 then
    perform pg_advisory_xact_lock(hashtext('equipo_reparto'));      -- que dos celulares no tomen el mismo puesto
    costo := public._equipo_costo();
    global := coalesce((select avg(valor) from public.equipo_resultados having count(*) >= 30), 180);
    -- Va a la bolsa donde un celular MÁS deja lo máximo. Cada uno que ya va le baja 8 % al siguiente (medido con
    -- los datos del 24 al 27 de diciembre): así se reparten solos cuando hay varias bolsas a la vez.
    select q.live, q.nombre, q.tarjeta, q.abre into b
    from public.equipo_bolsas q
    cross join lateral (select (coalesce(sum(r.valor), 0) + 5 * global) / (count(*) + 5) media from public.equipo_resultados r where r.live = q.live) m
    cross join lateral (select count(*) van from public.equipo_llamadas l where l.live = q.live and abs(extract(epoch from l.abre - q.abre)) < 15) l
    where q.abre between now() + interval '45 seconds' and now() + interval '5 minutes'
      and q.por is distinct from c.id and l.van < tope
      and m.media * power(0.92, l.van + 1) > costo
      and not exists (select 1 from public.equipo_llamadas y where y.cuenta_id = c.id and abs(extract(epoch from y.abre - q.abre)) < 50)
      and not exists (select 1 from unnest(coalesce(p_ocupado, '{}')) o where abs(extract(epoch from q.abre - now()) - o) < 50)
    order by m.media * power(0.92, l.van + 1) desc limit 1;
    if found then
      insert into public.equipo_llamadas (cuenta_id, live, abre) values (c.id, b.live, b.abre);
      v_ir := jsonb_build_object('live', b.nombre, 'tarjeta', b.tarjeta, 'en', floor(extract(epoch from b.abre - now()))::int);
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
      delete from public.equipo_bolsas; delete from public.equipo_vacios;
      update public.config set valor = '2', cambiado = now() where clave = 'equipo_nivel';
    end if;
    update public.config set valor = case when p_activo then 'on' else 'off' end, cambiado = now() where clave = 'equipo';
  end if;
  return (select jsonb_build_object('activo', valor = 'on', 'cambiado', cambiado,
      'nivel', (select valor::int from public.config where clave = 'equipo_nivel'),
      'llamadas', (select count(*) from public.equipo_llamadas where abre between now() - interval '24 hours' and now()),
      'ganadas', (select count(*) from public.equipo_resultados where llamado and gano and ts > now() - interval '24 hours'))
    from public.config where clave = 'equipo');
end $$;

revoke execute on function public._live(text), public._equipo_costo(), public._equipo_ajustar() from public, anon, authenticated;
grant execute on function public.equipo(text, boolean, int[], jsonb), public.admin_equipo(text, boolean) to anon, authenticated;
commit;
