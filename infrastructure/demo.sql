create table customers(id serial primary key,email text unique not null);
insert into customers(email) values('demo@example.org');
