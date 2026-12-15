-- Order items move on from ordered (guide §22.11, ADR-041). The modules downstream move them
-- through orders' API inside their own transaction, so the application may now change an item's
-- status, and nothing else about it: a visit and the rest of its items still never change.

grant update (status) on orders.order_item to labos_app;
