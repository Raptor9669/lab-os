-- The days a visit's patient may have been born on (ADR-128): one day for a birth date they knew, and
-- a period for a year or an age they gave. A visit made before this with an approximate birth date
-- keeps the widest: a year before it, to the end of its year.
alter table orders.visit
  add column patient_born_from  date,
  add column patient_born_until date;

alter table orders.visit_patient_correction
  add column patient_born_from  date,
  add column patient_born_until date;

update orders.visit
   set patient_born_from = case when patient_birth_approximate then patient_birth_date - interval '1 year' else patient_birth_date end,
       patient_born_until = case when patient_birth_approximate
         then make_date(extract(year from patient_birth_date)::integer, 12, 31) else patient_birth_date end;

update orders.visit_patient_correction
   set patient_born_from = case when patient_birth_approximate then patient_birth_date - interval '1 year' else patient_birth_date end,
       patient_born_until = case when patient_birth_approximate
         then make_date(extract(year from patient_birth_date)::integer, 12, 31) else patient_birth_date end;

alter table orders.visit
  alter column patient_born_from set not null,
  alter column patient_born_until set not null,
  add constraint visit_patient_born check (patient_birth_date between patient_born_from and patient_born_until);

alter table orders.visit_patient_correction
  alter column patient_born_from set not null,
  alter column patient_born_until set not null,
  add constraint visit_patient_correction_born check (patient_birth_date between patient_born_from and patient_born_until);
