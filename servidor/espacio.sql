-- Espacio del servidor: el registro técnico se guarda 7 días en vez de 31. Es aparte de equipo.sql.
-- Las bolsas ganadas (tipo 'captura'), las horas trabajadas y los totales por mes se guardan igual que antes.
-- OJO: lo que borra no se puede recuperar. Solo cambia _compactar(), que ya corre sola cada noche (3:30 a. m. en Colombia).
create or replace function public._compactar()
returns void language plpgsql security definer set search_path to 'public', 'extensions'
as $function$
declare corte timestamptz := (date_trunc('day', now() at time zone 'America/Bogota') - interval '31 days') at time zone 'America/Bogota';
begin
  delete from public.eventos where tipo <> 'captura' and ts < now() - interval '7 days';     -- lo único nuevo
  if not exists (select 1 from public.eventos where ts < corte limit 1) and not exists (select 1 from public.actividad where b < corte limit 1) then return; end if;
  insert into public.resumen_mes as r (cuenta_id, mes, mon, bc, cap, perd, horas)
  select u.cuenta_id, u.mes, sum(u.mon), sum(u.bc), sum(u.cap), sum(u.perd), sum(u.n) / 12.0 from (
    select e.cuenta_id, date_trunc('month', e.ts at time zone 'America/Bogota')::date mes,
      coalesce(sum(e.cantidad) filter (where e.moneda='monedas'),0) mon, coalesce(sum(e.cantidad) filter (where e.moneda='bc'),0) bc,
      count(*) cap, 0 perd, 0 n
    from public.eventos e where e.tipo='captura' and e.ts < corte group by 1, 2
    union all
    select a.cuenta_id, date_trunc('month', a.b at time zone 'America/Bogota')::date, 0, 0, 0, sum(bit_count(a.perd::int::bit(5))), count(*)
    from public.actividad a where a.b < corte group by 1, 2) u
  group by 1, 2
  on conflict (cuenta_id, mes) do update set mon = r.mon + excluded.mon, bc = r.bc + excluded.bc,
    cap = r.cap + excluded.cap, perd = r.perd + excluded.perd, horas = r.horas + excluded.horas;
  delete from public.eventos where ts < corte;
  delete from public.actividad where b < corte;
end $function$;
