package dev.nbt.workbench;

/** Endpoint changes must not prevent read-only collection. Cross-key association is explicit. */
final class StoreReviewTarget {
    static boolean identified(StoreOperationState receipt){return receipt.operation.matches("[0-9a-f]{32}")&&receipt.kit.matches("[0-9a-f]{64}");}
    static String fingerprint(String target){int split=target.lastIndexOf('|');return split<0?"":target.substring(split+1);}
    static boolean sameKey(String saved,String current){
        if(saved.startsWith("BT:")||current.startsWith("BT:"))return false;
        String key=fingerprint(saved);return !key.isBlank()&&key.equals(fingerprint(current));
    }
    static boolean canAssociate(StoreOperationState receipt,String current,boolean sameVehicleConfirmed){
        return identified(receipt)&&!receipt.target.startsWith("BT:")&&(receipt.target.equals(current)||sameKey(receipt.target,current)||sameVehicleConfirmed);
    }
    static StoreOperationState legacy(String raw){
        if(raw==null||raw.length()>2048)return null;
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\AUNCONFIRMED\\noperation=([0-9a-f]{32})\\nkit=([0-9a-f]{64})(?:\\n[0-9TZ:.+\\-]+)?\\n?\\z").matcher(raw.replace("\r\n","\n"));
        return m.matches()?new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,m.group(1),m.group(2),"LEGACY-UNBOUND"):null;
    }
}
