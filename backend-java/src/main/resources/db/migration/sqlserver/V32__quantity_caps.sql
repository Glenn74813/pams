-- Same as PostgreSQL V32: stock can never go below zero.
ALTER TABLE [stocks] ADD CONSTRAINT [stocks_quantity_check] CHECK ([quantity] >= 0);
ALTER TABLE [items] ADD CONSTRAINT [items_current_stock_check] CHECK ([current_stock] >= 0);
