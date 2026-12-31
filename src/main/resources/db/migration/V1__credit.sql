create table roles(name text primary key);
insert into roles values ('ADMIN'),('LOAN_OFFICER'),('REVIEWER');
create table users(id uuid primary key, username text unique not null, password_hash text not null, role text not null references roles);
create table policies(version bigint generated always as identity primary key,
 minimum numeric not null check(minimum>0), ceiling numeric not null check(ceiling>0),
 review_at numeric not null, reject_at numeric not null, check(review_at>0 and review_at<reject_at and reject_at<=100));
insert into policies(minimum,ceiling,review_at,reject_at) values(2000,100000,35,50);
create table loans(id uuid primary key,owner_id uuid not null references users,
 request_key text not null, fingerprint text not null, revision int not null default 1,
 status text not null check(status in ('QUEUED','FAILED','APPROVED','REJECTED','MANUAL_REVIEW')),
 created timestamptz default now() not null,unique(owner_id,request_key));
create index loan_search on loans(status,created desc);
create index loan_owner on loans(owner_id,created desc);
create table profiles(loan uuid references loans, revision int, income numeric not null check(income>0),
 liabilities numeric not null check(liabilities>=0), obligations numeric not null check(obligations>=0),
 employment text not null, amount numeric not null check(amount>0), months int not null check(months between 1 and 360),
 primary key(loan,revision));
create table events(id uuid primary key,loan uuid not null, revision int not null,policy bigint not null references policies,
 state text not null default 'READY' check(state in ('READY','SENT','DONE','DEAD')),
 attempts int not null default 0, due timestamptz not null default now(), unique(loan,revision),
 foreign key(loan,revision) references profiles);
create index pending on events(due) where state in ('READY','SENT');
create table evaluations(event uuid primary key references events, dti numeric not null, risk text not null, reasons text not null);
create table decisions(id uuid primary key,event uuid not null references evaluations,kind text not null check(kind in ('AUTO','MANUAL')),
 outcome text not null check(outcome in ('APPROVED','REJECTED','MANUAL_REVIEW')), reason text not null,actor uuid references users,
 evaluated timestamptz not null default clock_timestamp(),unique(event,kind));
create table audit(id bigint generated always as identity primary key, loan uuid references loans, actor uuid references users,
 action text not null, recorded timestamptz not null default clock_timestamp());
create index history on audit(loan,id);
