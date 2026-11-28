-- V62: Structured dish tags (auto cold-start + admin override) and portion-budget search index.

CREATE TABLE foodtime.dish_tags (
    code TEXT PRIMARY KEY,
    dimension TEXT NOT NULL CHECK (dimension IN ('category', 'ingredient', 'method', 'style')),
    label TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE foodtime.dish_tag_assignments (
    dish_id UUID NOT NULL REFERENCES foodtime.dishes(id) ON DELETE CASCADE,
    tag_code TEXT NOT NULL REFERENCES foodtime.dish_tags(code) ON DELETE RESTRICT,
    source TEXT NOT NULL DEFAULT 'auto' CHECK (source IN ('auto', 'admin')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (dish_id, tag_code)
);

CREATE INDEX ix_dish_tag_assignments_tag_dish
    ON foodtime.dish_tag_assignments (tag_code, dish_id);

ALTER TABLE foodtime.dishes
    ADD COLUMN tags_customized BOOLEAN NOT NULL DEFAULT false;

CREATE INDEX ix_dishes_active_portion_price
    ON foodtime.dishes (price, id)
    WHERE status = 'active' AND price IS NOT NULL AND price_unit IN ('serving', 'bowl');

INSERT INTO foodtime.dish_tags (code, dimension, label, sort_order) VALUES
    ('rice', 'category', '米饭/盖饭', 10),
    ('noodle', 'category', '面食/粉面', 20),
    ('western', 'category', '西餐/轻食', 30),
    ('breakfast', 'category', '粥饼/早点', 40),
    ('home_dish', 'category', '小炒/家常菜', 50),
    ('pork', 'ingredient', '猪肉', 110),
    ('poultry', 'ingredient', '鸡鸭禽类', 120),
    ('beef_lamb', 'ingredient', '牛羊肉', 130),
    ('seafood', 'ingredient', '鱼虾海鲜', 140),
    ('vegetarian', 'ingredient', '素菜/蛋豆', 150),
    ('steamed', 'method', '蒸', 210),
    ('stewed', 'method', '炖/煮/汤', 220),
    ('stir_fried', 'method', '炒/煎', 230),
    ('roasted', 'method', '烤', 240),
    ('fried', 'method', '炸/酥脆', 250),
    ('cold_braised', 'method', '凉拌/卤', 260),
    ('healthy', 'style', '健康清淡', 310),
    ('spicy', 'style', '香辣/麻辣', 320),
    ('savory', 'style', '下饭重口', 330);

-- Cold-start auto-tagging backfill for existing dishes (keeps source='auto'; admin edits override).
WITH src AS (
    SELECT
        d.id,
        btrim(COALESCE(d.name, '')) AS dish_name,
        btrim(COALESCE(s.name, '')) AS stall_name,
        COALESCE(d.name, '') || ' ' || COALESCE(d.description, '') AS dish_txt
    FROM foodtime.dishes d
    JOIN foodtime.stalls s ON s.id = d.stall_id
),
raw_cats AS (
    SELECT
        id, dish_name, stall_name, dish_txt,
        (dish_txt ~ '(米饭|盖浇|盖饭|拌饭|煲仔|炒饭|卤肉饭|咖喱饭|烩饭|套餐饭|丼|石锅拌饭|烤肉饭|鸡排饭|鸡腿饭|猪脚饭|焖饭|焗饭|烤盘饭|木桶饭)' OR dish_name ~ '饭($|[（(])') AS d_rice,
        (dish_txt ~ '(面|粉|拉面|刀削|米线|馄饨|饺子|抄手|河粉|牛河|炒河|肠粉|宽粉|油泼|板面|热干面|炸酱面|牛肉面|酸辣粉|螺蛳粉|粉丝|乌冬|意面|凉皮)') AS d_noodle,
        (dish_txt ~ '(汉堡|披萨|意面|牛排|薯条|鸡排|三明治|沙拉|轻食|热狗|炸鸡|帕尼尼|卷饼|吐司|焗饭|咖喱|可乐鸡|鸡米花|鸡块|上校鸡)') AS d_western,
        (dish_txt ~ '(粥|饼|包子|肉包|菜包|小笼|生煎|馒头|花卷|油条|豆浆|汤圆|煎饼|手抓饼|肉夹馍|烧麦|锅贴|油饼|鸡蛋灌饼|发糕|豆花|豆腐脑)') AS d_breakfast,
        (stall_name ~ '(米饭|盖浇|盖饭|拌饭|煲仔|炒饭|卤肉饭|咖喱饭|烩饭|套餐饭|丼|石锅拌饭|烤肉饭|鸡排饭|鸡腿饭|猪脚饭|焖饭|焗饭|烤盘饭|木桶饭)') AS s_rice,
        (stall_name ~ '(面|粉|拉面|刀削|米线|馄饨|饺子|抄手|河粉|牛河|炒河|肠粉|宽粉|油泼|板面|热干面|炸酱面|牛肉面|酸辣粉|螺蛳粉|粉丝|乌冬|意面|凉皮)') AS s_noodle,
        (stall_name ~ '(汉堡|披萨|意面|牛排|薯条|鸡排|三明治|沙拉|轻食|热狗|炸鸡|帕尼尼|卷饼|吐司|焗饭|咖喱|可乐鸡|鸡米花|鸡块|上校鸡)') AS s_western,
        (stall_name ~ '(粥|饼|包子|肉包|菜包|小笼|生煎|馒头|花卷|油条|豆浆|汤圆|煎饼|手抓饼|肉夹馍|烧麦|锅贴|油饼|鸡蛋灌饼|发糕|豆花|豆腐脑)') AS s_breakfast,
        (dish_name ~ '(炒|炖|清蒸|红烧|水煮|干锅|凉拌|糖醋|宫保|鱼香)') AS is_home_entree
    FROM src
),
flags AS (
    SELECT
        id,
        (d_rice OR (NOT (d_rice OR d_noodle OR d_western OR d_breakfast) AND NOT is_home_entree AND s_rice AND NOT (s_noodle OR s_western OR s_breakfast))) AS is_rice,
        (d_noodle OR (NOT (d_rice OR d_noodle OR d_western OR d_breakfast) AND NOT is_home_entree AND s_noodle AND NOT (s_rice OR s_western OR s_breakfast))) AS is_noodle,
        (d_western OR (NOT (d_rice OR d_noodle OR d_western OR d_breakfast) AND NOT is_home_entree AND s_western AND NOT (s_rice OR s_noodle OR s_breakfast))) AS is_western,
        (d_breakfast OR (NOT (d_rice OR d_noodle OR d_western OR d_breakfast) AND NOT is_home_entree AND s_breakfast AND NOT (s_rice OR s_noodle OR s_western))) AS is_breakfast,
        (dish_txt ~ '(鱼香肉丝|猪|排骨|五花|里脊|肉丝|肉片|回锅|梅菜|东坡|红烧肉|肘子|猪脚|猪蹄|肥肠|肚丝|叉烧|卤肉|小酥肉|肉末|肉沫|狮子头|锅包肉|古老肉|咕噜肉|培根|火腿|腊肉|香肠|肉燥|大排|肉丸|丸子|肉夹馍|肉包|鲜肉|杀猪菜|把子肉)') AS is_pork,
        (dish_txt ~ '(鸡|鸭|鹅|翅|鸡腿|鸭腿|鸡排|鸡柳|鸡块|鸡米花|鸡胸|奥尔良|黄焖|宫保|辣子鸡|口水鸡|白斩鸡|大盘鸡|照烧鸡|椒麻鸡|烤鸭)') AS is_poultry,
        (dish_txt ~ '(牛|羊|肥牛|牛腩|牛肉|牛柳|牛排|羊杂|羊肉|孜然羊|肥羊)') AS is_beef_lamb,
        (regexp_replace(dish_txt, '鱼香', '', 'g') ~ '(鱼|虾|蟹|鱿|花甲|贝|海鲜|带鱼|巴沙|鳕|鳗|鲍|蚝|蛤|蛏|螺|三文鱼|金枪鱼|龙利)') AS is_seafood,
        (dish_txt ~ '(素|青菜|小白菜|白菜|豆腐|茄子|土豆|西兰花|冬瓜|西红柿|番茄|鸡蛋|荷包蛋|菌|菇|木耳|藕|豆角|娃娃菜|油麦菜|生菜|菠菜|海带|花菜|包菜|菜心|黄瓜|青椒|豆芽|腐竹|千页|南瓜|玉米|紫薯|沙拉|蔬菜)') AS has_veg,
        (dish_txt ~ '(清蒸|蒸|粉蒸|小笼|烧麦|蒸饺|蒸蛋|发糕)') AS is_steamed,
        (dish_txt ~ '(炖|煮|汤|煲|焖|砂锅|清炖|烩|酸菜鱼|水煮|毛血旺|冒菜|麻辣烫|胡辣汤|瓦罐|关东煮|炖菜|罗宋汤)') AS is_stewed,
        (dish_txt ~ '(炒|爆|煎|干锅|铁板|香锅|小炒|溜|熘|扒|锅贴|生煎|煎饼|手抓饼|回锅|宫保|鱼香)') AS is_stir_fried,
        (dish_txt ~ '(烤|炙|炭烤|铁板烤|奥尔良|烤鸭|烤鱼|烤肉|烤冷面|烤肠|焗)') AS is_roasted,
        (dish_txt ~ '(炸|脆|酥|油条|薯条|鸡排|鸡米花|鸡块|天妇罗|锅包肉|小酥肉|麻球|油饼)') AS is_fried,
        (dish_txt ~ '(凉拌|拌|卤|白灼|口水|手撕|拍黄瓜|凉皮|凉面|拌面|拌粉|沙拉|冰粉)') AS is_cold_braised,
        (dish_txt ~ '(清炒|白灼|清蒸|蒸蛋|水煮菜|沙拉|轻食|鸡胸|低脂|减脂|荞麦|粗粮|杂粮|燕麦|玉米|紫薯|南瓜|冬瓜|西兰花|菌|菇|清炖|清汤|小白菜|青菜|粥|豆浆|凉拌黄瓜)') AS has_healthy,
        (dish_txt ~ '(辣|麻|香锅|冒菜|水煮|毛血旺|剁椒|酸辣|口水|藤椒|泡椒|红油|干锅|川|湘|麻辣|尖椒|小米椒|辣椒)') AS is_spicy,
        (dish_txt ~ '(红烧|卤|干锅|香锅|回锅|梅菜|鱼香|宫保|糖醋|酱爆|酱烧|照烧|黑椒|咖喱|黄焖|孜然|铁板|麻婆|肉燥|肥肠|把子肉|酸菜|重口)') AS is_savory
    FROM raw_cats
),
derived AS (
    SELECT id, 'rice' AS tag_code FROM flags WHERE is_rice
    UNION ALL SELECT id, 'noodle' FROM flags WHERE is_noodle
    UNION ALL SELECT id, 'western' FROM flags WHERE is_western
    UNION ALL SELECT id, 'breakfast' FROM flags WHERE is_breakfast
    UNION ALL SELECT id, 'home_dish' FROM flags WHERE NOT (is_rice OR is_noodle OR is_western OR is_breakfast)
    UNION ALL SELECT id, 'pork' FROM flags WHERE is_pork
    UNION ALL SELECT id, 'poultry' FROM flags WHERE is_poultry
    UNION ALL SELECT id, 'beef_lamb' FROM flags WHERE is_beef_lamb
    UNION ALL SELECT id, 'seafood' FROM flags WHERE is_seafood
    UNION ALL SELECT id, 'vegetarian' FROM flags WHERE has_veg AND NOT (is_pork OR is_poultry OR is_beef_lamb OR is_seafood)
    UNION ALL SELECT id, 'steamed' FROM flags WHERE is_steamed
    UNION ALL SELECT id, 'stewed' FROM flags WHERE is_stewed
    UNION ALL SELECT id, 'stir_fried' FROM flags WHERE is_stir_fried
    UNION ALL SELECT id, 'roasted' FROM flags WHERE is_roasted
    UNION ALL SELECT id, 'fried' FROM flags WHERE is_fried
    UNION ALL SELECT id, 'cold_braised' FROM flags WHERE is_cold_braised
    UNION ALL SELECT id, 'healthy' FROM flags
        WHERE (has_healthy OR (has_veg AND NOT (is_pork OR is_poultry OR is_beef_lamb OR is_seafood) AND (is_steamed OR is_cold_braised)))
          AND NOT (is_fried OR is_spicy OR is_roasted)
    UNION ALL SELECT id, 'spicy' FROM flags WHERE is_spicy
    UNION ALL SELECT id, 'savory' FROM flags WHERE is_savory
)
INSERT INTO foodtime.dish_tag_assignments (dish_id, tag_code, source)
SELECT DISTINCT id, tag_code, 'auto'
FROM derived
ON CONFLICT (dish_id, tag_code) DO NOTHING;

CREATE TRIGGER public_catalog_changed
    AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON foodtime.dish_tags
    FOR EACH STATEMENT EXECUTE FUNCTION foodtime.bump_public_catalog_revision();

CREATE TRIGGER public_catalog_changed
    AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON foodtime.dish_tag_assignments
    FOR EACH STATEMENT EXECUTE FUNCTION foodtime.bump_public_catalog_revision();
