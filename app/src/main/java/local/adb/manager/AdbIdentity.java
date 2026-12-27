package local.adb.manager;

import java.util.Locale;

final class AdbIdentity {
    static String icon(String model,String characteristics){
        String features=","+characteristics.toLowerCase(Locale.ROOT).replace(" ","")+",";
        if(features.contains(",tv,")||features.contains(",television,")||features.contains(",leanback,"))
            return "tv";
        String name=model.toLowerCase(Locale.ROOT);
        if(name.matches(".*\\b(tv|television|chromecast|bravia)\\b.*"))return "tv";
        return model.isEmpty()&&characteristics.isEmpty()?"plug":"phone";
    }
    static String label(String model,String address){
        return model.trim().isEmpty()?address:model.trim();
    }
}
