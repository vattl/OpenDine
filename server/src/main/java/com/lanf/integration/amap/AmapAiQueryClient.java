package com.lanf.integration.amap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.AmapRouteProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 高德地图 Web 服务客户端（供 AI 经营助手调用）：
 * 1. 实时天气 + 未来 4 天预报（/v3/weather/weatherInfo）
 * 2. 地图关键词搜索与门店周边 POI 搜索（/v3/place/text、/v3/place/around）
 */
@Component
public class AmapAiQueryClient {

    private static final Logger log = LoggerFactory.getLogger(AmapAiQueryClient.class);
    private static final int CONNECT_MS = 6000;
    private static final int READ_MS = 8000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired(required = false)
    private AmapRouteProperties properties;

    public String resolveKey() {
        if (properties != null && StringUtils.hasText(properties.getWebKey())) {
            return properties.getWebKey().trim();
        }
        String env = System.getenv("AMAP_WEB_KEY");
        if (StringUtils.hasText(env)) {
            return env.trim();
        }
        String prop = System.getProperty("AMAP_WEB_KEY");
        return StringUtils.hasText(prop) ? prop.trim() : "";
    }

    public Map<String, Object> queryWeather(String cityInput, String extensions) {
        return queryWeather(cityInput, extensions, null, null, null, null);
    }

    public Map<String, Object> queryWeather(String cityInput, String extensions,
                                            Double shopLng, Double shopLat,
                                            String shopAddress, String shopName) {
        String key = resolveKey();
        if (!StringUtils.hasText(key)) {
            return errorMap("服务器未配置高德 AMAP_WEB_KEY，暂无法查询实时天气。");
        }
        String explicitCity = StringUtils.hasText(cityInput) ? cityInput.trim() : "";
        String queryCity = "";
        String displayLocation = "";
        String locationSource = "";

        if (StringUtils.hasText(explicitCity)) {
            locationSource = "user_specified";
            String adcode = resolveCityAdcode(key, explicitCity);
            if (adcode.matches("^\\d{6}$")) {
                queryCity = adcode;
                displayLocation = explicitCity;
            } else {
                GeoInfo geo = geocodeAddress(key, explicitCity);
                if (geo != null && StringUtils.hasText(geo.adcode)) {
                    queryCity = geo.adcode;
                    displayLocation = geo.label(explicitCity);
                } else {
                    queryCity = explicitCity;
                    displayLocation = explicitCity;
                }
            }
        } else {
            GeoInfo geo = null;
            if (shopLng != null && shopLat != null && shopLng != 0.0 && shopLat != 0.0) {
                geo = reverseGeocode(key, shopLng, shopLat);
                if (geo != null && StringUtils.hasText(geo.adcode)) {
                    locationSource = "shop_coordinates";
                }
            }
            if ((geo == null || !StringUtils.hasText(geo.adcode)) && StringUtils.hasText(shopAddress)) {
                geo = geocodeAddress(key, shopAddress.trim());
                if (geo != null && StringUtils.hasText(geo.adcode)) {
                    locationSource = "shop_address";
                }
            }
            if (geo == null || !StringUtils.hasText(geo.adcode)) {
                return errorMap("当前门店尚未配置有效的经纬度或可解析的店铺地址，无法自动定位天气；请直接指定城市或区县名称，或在门店设置中补充地址与定位。");
            }
            queryCity = geo.adcode;
            displayLocation = geo.label(StringUtils.hasText(shopAddress) ? shopAddress.trim() : geo.adcode);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("queryCity", displayLocation);
        data.put("adcode", queryCity);
        data.put("locationSource", locationSource);
        if (StringUtils.hasText(shopName)) data.put("shopName", shopName);
        if (StringUtils.hasText(shopAddress)) data.put("shopAddress", shopAddress);

        StringBuilder summary = new StringBuilder();
        try {
            // 实时天气
            JsonNode baseRoot = getJson("https://restapi.amap.com/v3/weather/weatherInfo?key="
                    + enc(key) + "&city=" + enc(queryCity) + "&extensions=base");
            if (baseRoot != null && "1".equals(baseRoot.path("status").asText())) {
                JsonNode lives = baseRoot.path("lives");
                if (lives.isArray() && lives.size() > 0) {
                    JsonNode live = lives.get(0);
                    Map<String, Object> liveMap = new LinkedHashMap<>();
                    liveMap.put("province", live.path("province").asText(""));
                    liveMap.put("city", live.path("city").asText(displayLocation));
                    liveMap.put("adcode", live.path("adcode").asText(queryCity));
                    liveMap.put("weather", live.path("weather").asText(""));
                    liveMap.put("temperature", live.path("temperature").asText(""));
                    liveMap.put("winddirection", live.path("winddirection").asText(""));
                    liveMap.put("windpower", live.path("windpower").asText(""));
                    liveMap.put("humidity", live.path("humidity").asText(""));
                    liveMap.put("reporttime", live.path("reporttime").asText(""));
                    data.put("live", liveMap);
                    String locPrefix = StringUtils.hasText(displayLocation)
                            ? displayLocation
                            : String.valueOf(liveMap.get("city"));
                    summary.append(String.format(Locale.ROOT,
                            "%s（气象站：%s）实时天气：%s，气温 %s℃，湿度 %s%%，%s风 %s级（发布时间 %s）。",
                            locPrefix, liveMap.get("city"), liveMap.get("weather"), liveMap.get("temperature"),
                            liveMap.get("humidity"), liveMap.get("winddirection"),
                            liveMap.get("windpower"), liveMap.get("reporttime")));
                }
            }

            // 未来预报
            if (!"base".equalsIgnoreCase(extensions)) {
                JsonNode allRoot = getJson("https://restapi.amap.com/v3/weather/weatherInfo?key="
                        + enc(key) + "&city=" + enc(queryCity) + "&extensions=all");
                if (allRoot != null && "1".equals(allRoot.path("status").asText())) {
                    JsonNode forecasts = allRoot.path("forecasts");
                    if (forecasts.isArray() && forecasts.size() > 0) {
                        JsonNode casts = forecasts.get(0).path("casts");
                        List<Map<String, Object>> castList = new ArrayList<>();
                        if (casts.isArray()) {
                            for (JsonNode c : casts) {
                                Map<String, Object> item = new LinkedHashMap<>();
                                item.put("date", c.path("date").asText(""));
                                item.put("week", c.path("week").asText(""));
                                item.put("dayweather", c.path("dayweather").asText(""));
                                item.put("nightweather", c.path("nightweather").asText(""));
                                item.put("daytemp", c.path("daytemp").asText(""));
                                item.put("nighttemp", c.path("nighttemp").asText(""));
                                item.put("daywind", c.path("daywind").asText(""));
                                item.put("daypower", c.path("daypower").asText(""));
                                castList.add(item);
                            }
                        }
                        data.put("forecasts", castList);
                        if (!castList.isEmpty()) {
                            summary.append(" 未来预报：");
                            for (Map<String, Object> c : castList) {
                                summary.append(String.format(Locale.ROOT,
                                        "%s 日间%s/夜间%s %s~%s℃；",
                                        c.get("date"), c.get("dayweather"), c.get("nightweather"),
                                        c.get("nighttemp"), c.get("daytemp")));
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("amap_weather_query_failed location={} err={}", displayLocation, ex.getMessage());
            return errorMap("高德天气查询失败：" + ex.getMessage());
        }

        if (summary.length() == 0) {
            return errorMap("未查询到「" + displayLocation + "」的天气信息，请确认城市或地址是否正确。");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary.toString());
        out.put("data", data);
        return out;
    }

    public GeoInfo resolveShopGeo(Double shopLng, Double shopLat, String shopAddress) {
        String key = resolveKey();
        if (!StringUtils.hasText(key)) return null;
        if (shopLng != null && shopLat != null && shopLng != 0.0 && shopLat != 0.0) {
            GeoInfo g = reverseGeocode(key, shopLng, shopLat);
            if (g != null && StringUtils.hasText(g.adcode)) {
                if (g.lng == null) g.lng = shopLng;
                if (g.lat == null) g.lat = shopLat;
                return g;
            }
        }
        if (StringUtils.hasText(shopAddress)) {
            return geocodeAddress(key, shopAddress.trim());
        }
        return null;
    }

    public Map<String, Object> searchPoi(String keywords, String cityInput,
                                         Double shopLng, Double shopLat,
                                         boolean aroundShop, int radiusMeters) {
        String key = resolveKey();
        if (!StringUtils.hasText(key)) {
            return errorMap("服务器未配置高德 AMAP_WEB_KEY，暂无法使用地图搜索。");
        }
        String kw = keywords == null ? "" : keywords.trim();
        if (kw.isEmpty()) {
            return errorMap("请提供要搜索的地点或关键词（如：烧烤、写字楼、地铁站、商圈）。");
        }
        int boundedRadius = Math.max(200, Math.min(radiusMeters > 0 ? radiusMeters : 2000, 50000));
        String city = StringUtils.hasText(cityInput) ? cityInput.trim() : "";

        try {
            String url;
            String mode;
            if (aroundShop && shopLng != null && shopLat != null) {
                mode = "around";
                url = "https://restapi.amap.com/v3/place/around?key=" + enc(key)
                        + "&location=" + enc(shopLng + "," + shopLat)
                        + "&keywords=" + enc(kw)
                        + "&radius=" + boundedRadius
                        + "&offset=10&page=1&extensions=base";
            } else {
                mode = "text";
                url = "https://restapi.amap.com/v3/place/text?key=" + enc(key)
                        + "&keywords=" + enc(kw)
                        + (city.isEmpty() ? "" : "&city=" + enc(city))
                        + "&offset=10&page=1&extensions=base";
            }

            JsonNode root = getJson(url);
            if (root == null || !"1".equals(root.path("status").asText())) {
                String info = root != null ? root.path("info").asText("未知错误") : "请求无响应";
                return errorMap("高德地图搜索失败：" + info);
            }

            List<Map<String, Object>> pois = new ArrayList<>();
            JsonNode rawPois = root.path("pois");
            if (rawPois.isArray()) {
                for (JsonNode p : rawPois) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", p.path("name").asText(""));
                    item.put("type", p.path("type").asText(""));
                    item.put("address", p.path("address").asText(""));
                    item.put("cityname", p.path("cityname").asText(""));
                    item.put("adname", p.path("adname").asText(""));
                    item.put("distance", p.path("distance").asText(""));
                    item.put("tel", p.path("tel").asText(""));
                    item.put("location", p.path("location").asText(""));
                    pois.add(item);
                }
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("mode", mode);
            data.put("keywords", kw);
            if (!city.isEmpty()) data.put("city", city);
            if ("around".equals(mode)) data.put("radiusMeters", boundedRadius);
            data.put("count", pois.size());
            data.put("pois", pois);

            StringBuilder summary = new StringBuilder();
            summary.append(String.format(Locale.ROOT,
                    "高德地图共搜到 %d 条「%s」相关地点%s：",
                    pois.size(), kw,
                    "around".equals(mode) ? ("（门店周边 " + boundedRadius + " 米内）")
                            : (city.isEmpty() ? "" : "（" + city + "）")));
            int limit = Math.min(pois.size(), 6);
            for (int i = 0; i < limit; i++) {
                Map<String, Object> p = pois.get(i);
                String dist = StringUtils.hasText(String.valueOf(p.get("distance")))
                        ? ("，距 " + p.get("distance") + "m") : "";
                summary.append(String.format(Locale.ROOT,
                        "%d.%s（%s%s%s）；",
                        i + 1, p.get("name"), p.get("adname"),
                        StringUtils.hasText(String.valueOf(p.get("address"))) ? (" " + p.get("address")) : "",
                        dist));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("summary", summary.toString());
            out.put("data", data);
            return out;
        } catch (Exception ex) {
            log.warn("amap_poi_search_failed kw={} err={}", kw, ex.getMessage());
            return errorMap("高德地图搜索异常：" + ex.getMessage());
        }
    }

    private String resolveCityAdcode(String key, String city) {
        if (city.matches("^\\d{6}$")) {
            return city;
        }
        try {
            JsonNode root = getJson("https://restapi.amap.com/v3/config/district?key="
                    + enc(key) + "&keywords=" + enc(city) + "&subdistrict=0");
            if (root != null && "1".equals(root.path("status").asText())) {
                JsonNode districts = root.path("districts");
                if (districts.isArray() && districts.size() > 0) {
                    String adcode = districts.get(0).path("adcode").asText("");
                    if (StringUtils.hasText(adcode)) {
                        return adcode;
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("amap_district_lookup_failed city={} err={}", city, ex.getMessage());
        }
        return city;
    }

    private GeoInfo reverseGeocode(String key, double lng, double lat) {
        try {
            JsonNode root = getJson("https://restapi.amap.com/v3/geocode/regeo?key="
                    + enc(key) + "&location=" + enc(lng + "," + lat) + "&extensions=base");
            if (root != null && "1".equals(root.path("status").asText())) {
                JsonNode regeo = root.path("regeocode");
                JsonNode comp = regeo.path("addressComponent");
                String adcode = textOrEmpty(comp.path("adcode"));
                if (StringUtils.hasText(adcode)) {
                    GeoInfo info = new GeoInfo();
                    info.adcode = adcode;
                    info.province = textOrEmpty(comp.path("province"));
                    info.city = textOrEmpty(comp.path("city"));
                    if (!StringUtils.hasText(info.city)) {
                        info.city = info.province;
                    }
                    info.district = textOrEmpty(comp.path("district"));
                    info.formattedAddress = textOrEmpty(regeo.path("formatted_address"));
                    info.lng = lng;
                    info.lat = lat;
                    return info;
                }
            }
        } catch (Exception ex) {
            log.debug("amap_regeo_failed lng={} lat={} err={}", lng, lat, ex.getMessage());
        }
        return null;
    }

    private GeoInfo geocodeAddress(String key, String address) {
        if (!StringUtils.hasText(address)) return null;
        try {
            JsonNode root = getJson("https://restapi.amap.com/v3/geocode/geo?key="
                    + enc(key) + "&address=" + enc(address));
            if (root != null && "1".equals(root.path("status").asText())) {
                JsonNode geocodes = root.path("geocodes");
                if (geocodes.isArray() && geocodes.size() > 0) {
                    JsonNode g = geocodes.get(0);
                    String adcode = textOrEmpty(g.path("adcode"));
                    GeoInfo info = new GeoInfo();
                    info.adcode = adcode;
                    info.province = textOrEmpty(g.path("province"));
                    info.city = textOrEmpty(g.path("city"));
                    if (!StringUtils.hasText(info.city)) {
                        info.city = info.province;
                    }
                    info.district = textOrEmpty(g.path("district"));
                    info.formattedAddress = textOrEmpty(g.path("formatted_address"));
                    String loc = textOrEmpty(g.path("location"));
                    if (loc.contains(",")) {
                        String[] parts = loc.split(",");
                        try {
                            info.lng = Double.parseDouble(parts[0].trim());
                            info.lat = Double.parseDouble(parts[1].trim());
                        } catch (Exception ignored) {
                        }
                    }
                    if (StringUtils.hasText(info.adcode) || (info.lng != null && info.lat != null)) {
                        return info;
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("amap_geo_failed address={} err={}", address, ex.getMessage());
        }
        return null;
    }

    private static String textOrEmpty(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || node.isArray() || node.isObject()) {
            return "";
        }
        return node.asText("").trim();
    }

    public static class GeoInfo {
        public String adcode;
        public String province;
        public String city;
        public String district;
        public String formattedAddress;
        public Double lng;
        public Double lat;

        public String label(String fallback) {
            StringBuilder sb = new StringBuilder();
            if (StringUtils.hasText(city)) sb.append(city);
            if (StringUtils.hasText(district) && !district.equals(city)) sb.append(district);
            return sb.length() > 0 ? sb.toString() : (StringUtils.hasText(formattedAddress) ? formattedAddress : fallback);
        }
    }

    private JsonNode getJson(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(CONNECT_MS);
        conn.setReadTimeout(READ_MS);
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(),
                    StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                return MAPPER.readTree(sb.toString());
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String enc(String val) {
        try {
            return URLEncoder.encode(val == null ? "" : val, "UTF-8");
        } catch (Exception e) {
            return val == null ? "" : val;
        }
    }

    private static Map<String, Object> errorMap(String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", message);
        out.put("data", Collections.singletonMap("error", message));
        return out;
    }
}
