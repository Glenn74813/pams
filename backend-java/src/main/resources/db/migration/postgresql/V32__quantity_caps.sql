-- Stock can never go below zero: a last line of defence behind the application's caps.
ALTER TABLE stocks ADD CONSTRAINT stocks_quantity_check CHECK (quantity >= 0);
ALTER TABLE items ADD CONSTRAINT items_current_stock_check CHECK (current_stock >= 0);
