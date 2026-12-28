-- Quita todo lo de "Celulares en equipo". Las bolsas, cuentas y totales no se tocan.
begin;
drop function if exists public.equipo(text, boolean, int[], jsonb), public.admin_equipo(text, boolean), public._equipo_ajustar(), public._equipo_costo(), public._live(text);
drop table if exists public.equipo_bolsas, public.equipo_idas, public.equipo_celulares, public.equipo_resultados, public.equipo_vacios;
delete from public.config where clave in ('equipo', 'equipo_nivel', 'equipo_control');
commit;
