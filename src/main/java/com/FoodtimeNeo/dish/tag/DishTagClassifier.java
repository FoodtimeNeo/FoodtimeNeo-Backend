package com.FoodtimeNeo.dish.tag;

import java.util.*;
import java.util.regex.Pattern;

/** Deterministic rule-based classifier aligned with V62 backfill rules for newly created/updated dishes. */
public final class DishTagClassifier {
    private static final Pattern RICE = Pattern.compile("(米饭|盖浇|盖饭|拌饭|煲仔|炒饭|卤肉饭|咖喱饭|烩饭|套餐饭|丼|石锅拌饭|烤肉饭|鸡排饭|鸡腿饭|猪脚饭|焖饭|焗饭|烤盘饭|木桶饭)");
    private static final Pattern NAME_ENDS_RICE = Pattern.compile("饭($|[（(])");
    private static final Pattern NOODLE = Pattern.compile("(面|粉|拉面|刀削|米线|馄饨|饺子|抄手|河粉|牛河|炒河|肠粉|宽粉|油泼|板面|热干面|炸酱面|牛肉面|酸辣粉|螺蛳粉|粉丝|乌冬|意面|凉皮)");
    private static final Pattern WESTERN = Pattern.compile("(汉堡|披萨|意面|牛排|薯条|鸡排|三明治|沙拉|轻食|热狗|炸鸡|帕尼尼|卷饼|吐司|焗饭|咖喱|可乐鸡|鸡米花|鸡块|上校鸡)");
    private static final Pattern BREAKFAST = Pattern.compile("(粥|饼|包子|肉包|菜包|小笼|生煎|馒头|花卷|油条|豆浆|汤圆|煎饼|手抓饼|肉夹馍|烧麦|锅贴|油饼|鸡蛋灌饼|发糕|豆花|豆腐脑)");
    private static final Pattern HOME_ENTREE_NAME = Pattern.compile("(炒|炖|清蒸|红烧|水煮|干锅|凉拌|糖醋|宫保|鱼香)");
    private static final Pattern PORK = Pattern.compile("(鱼香肉丝|猪|排骨|五花|里脊|肉丝|肉片|回锅|梅菜|东坡|红烧肉|肘子|猪脚|猪蹄|肥肠|肚丝|叉烧|卤肉|小酥肉|肉末|肉沫|狮子头|锅包肉|古老肉|咕噜肉|培根|火腿|腊肉|香肠|肉燥|大排|肉丸|丸子|肉夹馍|肉包|鲜肉|杀猪菜|把子肉)");
    private static final Pattern POULTRY = Pattern.compile("(鸡|鸭|鹅|翅|鸡腿|鸭腿|鸡排|鸡柳|鸡块|鸡米花|鸡胸|奥尔良|黄焖|宫保|辣子鸡|口水鸡|白斩鸡|大盘鸡|照烧鸡|椒麻鸡|烤鸭)");
    private static final Pattern BEEF_LAMB = Pattern.compile("(牛|羊|肥牛|牛腩|牛肉|牛柳|牛排|羊杂|羊肉|孜然羊|肥羊)");
    private static final Pattern SEAFOOD = Pattern.compile("(鱼|虾|蟹|鱿|花甲|贝|海鲜|带鱼|巴沙|鳕|鳗|鲍|蚝|蛤|蛏|螺|三文鱼|金枪鱼|龙利)");
    private static final Pattern VEG = Pattern.compile("(素|青菜|小白菜|白菜|豆腐|茄子|土豆|西兰花|冬瓜|西红柿|番茄|鸡蛋|荷包蛋|菌|菇|木耳|藕|豆角|娃娃菜|油麦菜|生菜|菠菜|海带|花菜|包菜|菜心|黄瓜|青椒|豆芽|腐竹|千页|南瓜|玉米|紫薯|沙拉|蔬菜)");
    private static final Pattern STEAMED = Pattern.compile("(清蒸|蒸|粉蒸|小笼|烧麦|蒸饺|蒸蛋|发糕)");
    private static final Pattern STEWED = Pattern.compile("(炖|煮|汤|煲|焖|砂锅|清炖|烩|酸菜鱼|水煮|毛血旺|冒菜|麻辣烫|胡辣汤|瓦罐|关东煮|炖菜|罗宋汤)");
    private static final Pattern STIR_FRIED = Pattern.compile("(炒|爆|煎|干锅|铁板|香锅|小炒|溜|熘|扒|锅贴|生煎|煎饼|手抓饼|回锅|宫保|鱼香)");
    private static final Pattern ROASTED = Pattern.compile("(烤|炙|炭烤|铁板烤|奥尔良|烤鸭|烤鱼|烤肉|烤冷面|烤肠|焗)");
    private static final Pattern FRIED = Pattern.compile("(炸|脆|酥|油条|薯条|鸡排|鸡米花|鸡块|天妇罗|锅包肉|小酥肉|麻球|油饼)");
    private static final Pattern COLD_BRAISED = Pattern.compile("(凉拌|拌|卤|白灼|口水|手撕|拍黄瓜|凉皮|凉面|拌面|拌粉|沙拉|冰粉)");
    private static final Pattern HEALTHY = Pattern.compile("(清炒|白灼|清蒸|蒸蛋|水煮菜|沙拉|轻食|鸡胸|低脂|减脂|荞麦|粗粮|杂粮|燕麦|玉米|紫薯|南瓜|冬瓜|西兰花|菌|菇|清炖|清汤|小白菜|青菜|粥|豆浆|凉拌黄瓜)");
    private static final Pattern SPICY = Pattern.compile("(辣|麻|香锅|冒菜|水煮|毛血旺|剁椒|酸辣|口水|藤椒|泡椒|红油|干锅|川|湘|麻辣|尖椒|小米椒|辣椒)");
    private static final Pattern SAVORY = Pattern.compile("(红烧|卤|干锅|香锅|回锅|梅菜|鱼香|宫保|糖醋|酱爆|酱烧|照烧|黑椒|咖喱|黄焖|孜然|铁板|麻婆|肉燥|肥肠|把子肉|酸菜|重口)");

    private DishTagClassifier() { }

    public static List<String> classify(String dishName, String description, String stallName) {
        String name = dishName == null ? "" : dishName.strip();
        String desc = description == null ? "" : description.strip();
        String stall = stallName == null ? "" : stallName.strip();
        String dishTxt = (name + " " + desc).strip();
        String fullTxt = (dishTxt + " " + stall).strip();
        if (fullTxt.isEmpty()) return List.of();

        LinkedHashSet<String> tags = new LinkedHashSet<>();
        boolean rice = RICE.matcher(dishTxt).find() || NAME_ENDS_RICE.matcher(name).find();
        boolean noodle = NOODLE.matcher(dishTxt).find();
        boolean western = WESTERN.matcher(dishTxt).find();
        boolean breakfast = BREAKFAST.matcher(dishTxt).find();
        if (!rice && !noodle && !western && !breakfast && !stall.isEmpty() && !HOME_ENTREE_NAME.matcher(name).find()) {
            boolean stRice = RICE.matcher(stall).find();
            boolean stNoodle = NOODLE.matcher(stall).find();
            boolean stWestern = WESTERN.matcher(stall).find();
            boolean stBreakfast = BREAKFAST.matcher(stall).find();
            int stallCategories = (stRice ? 1 : 0) + (stNoodle ? 1 : 0) + (stWestern ? 1 : 0) + (stBreakfast ? 1 : 0);
            if (stallCategories == 1) {
                rice = stRice;
                noodle = stNoodle;
                western = stWestern;
                breakfast = stBreakfast;
            }
        }
        if (rice) tags.add("rice");
        if (noodle) tags.add("noodle");
        if (western) tags.add("western");
        if (breakfast) tags.add("breakfast");
        if (!rice && !noodle && !western && !breakfast) tags.add("home_dish");

        boolean pork = PORK.matcher(dishTxt).find();
        boolean poultry = POULTRY.matcher(dishTxt).find();
        boolean beefLamb = BEEF_LAMB.matcher(dishTxt).find();
        boolean seafood = SEAFOOD.matcher(dishTxt.replace("鱼香", "")).find();
        boolean veg = VEG.matcher(dishTxt).find();
        if (pork) tags.add("pork");
        if (poultry) tags.add("poultry");
        if (beefLamb) tags.add("beef_lamb");
        if (seafood) tags.add("seafood");
        boolean vegetarian = veg && !pork && !poultry && !beefLamb && !seafood;
        if (vegetarian) tags.add("vegetarian");

        boolean steamed = STEAMED.matcher(dishTxt).find();
        boolean stewed = STEWED.matcher(dishTxt).find();
        boolean stirFried = STIR_FRIED.matcher(dishTxt).find();
        boolean roasted = ROASTED.matcher(dishTxt).find();
        boolean fried = FRIED.matcher(dishTxt).find();
        boolean coldBraised = COLD_BRAISED.matcher(dishTxt).find();
        if (steamed) tags.add("steamed");
        if (stewed) tags.add("stewed");
        if (stirFried) tags.add("stir_fried");
        if (roasted) tags.add("roasted");
        if (fried) tags.add("fried");
        if (coldBraised) tags.add("cold_braised");

        boolean spicy = SPICY.matcher(dishTxt).find();
        boolean savory = SAVORY.matcher(dishTxt).find();
        boolean healthy = (HEALTHY.matcher(dishTxt).find() || (vegetarian && (steamed || coldBraised)))
                && !fried && !spicy && !roasted;
        if (healthy) tags.add("healthy");
        if (spicy) tags.add("spicy");
        if (savory) tags.add("savory");

        return DishTagCatalog.normalizeCodes(new ArrayList<>(tags));
    }
}
