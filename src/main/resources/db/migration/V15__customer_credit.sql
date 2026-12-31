alter table cliente add column limite_credito numeric(15,2) check (limite_credito >= 0);
create index idx_pagare_cartera on pagare (empresa_id, cliente_id, fecha_vencimiento);
