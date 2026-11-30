-- V63: Refine display label for the savory dish tag from '下饭重口' to '下饭'.

UPDATE foodtime.dish_tags
SET label = '下饭'
WHERE code = 'savory';
