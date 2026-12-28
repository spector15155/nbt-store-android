package dev.nbt.workbench;

import java.util.EnumSet;

/** Recompute from live HU state after every acknowledged action. */
final class HuSetup {
    enum Step { INSTALL_AGENT, START_AGENT, INSTALL_STORE, START_STORE, AGENT_AUTO, STORE_AUTO, READY, REVIEW }
    final Boolean auto;
    final boolean includeStore;
    private final EnumSet<Step> sent=EnumSet.noneOf(Step.class);
    HuSetup(Boolean auto){this(auto,true);}
    HuSetup(Boolean auto,boolean includeStore){this.auto=auto;this.includeStore=includeStore;}

    Step next(HuOverview hu,String digest,String store,String agent,boolean owner){
        HuOverview.Version av=HuOverview.compare(hu.agentVersion(),agent);
        boolean matches=!digest.isEmpty() && digest.equals(hu.storeKit());
        if(includeStore && !matches && !hu.storeAbsent() &&
                HuOverview.compare(HuOverview.storeVersion(hu.storeKit(),digest,store),store)!=HuOverview.Version.OLDER)
            return Step.REVIEW;
        if(av==HuOverview.Version.UNKNOWN || av==HuOverview.Version.NEWER && !owner)return Step.REVIEW;
        if(av==HuOverview.Version.ABSENT || av==HuOverview.Version.OLDER || !owner)return once(Step.INSTALL_AGENT);
        if(hu.agentPid()<0)return Step.REVIEW;
        if(hu.agentPid()==0)return sent.contains(Step.INSTALL_AGENT)?Step.REVIEW:once(Step.START_AGENT);
        if(!includeStore){
            if(auto==null || (auto?"on":"off").equals(hu.agentAutostart()))return Step.READY;
            return once(Step.AGENT_AUTO);
        }
        if(!matches)return once(Step.INSTALL_STORE);
        if(!hu.managerState().equals("running")){
            if(!hu.managerState().equals("inactive") || sent.contains(Step.INSTALL_STORE))return Step.REVIEW;
            return once(Step.START_STORE);
        }
        if(auto!=null){
            String wanted=auto?"on":"off";
            if(hu.agentAutostart().equals("unknown") || hu.storeAutostart().equals("unknown"))return Step.REVIEW;
            if(!wanted.equals(hu.agentAutostart()))return once(Step.AGENT_AUTO);
            if(!wanted.equals(hu.storeAutostart()))return once(Step.STORE_AUTO);
        }
        return Step.READY;
    }

    private Step once(Step step){return sent.add(step)?step:Step.REVIEW;}
}
