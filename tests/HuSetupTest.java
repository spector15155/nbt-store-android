package dev.nbt.workbench;

import static dev.nbt.workbench.HuSetup.Step.*;

public class HuSetupTest {
    static final String KIT=StoreBaseline.RELEASE_0126.get("bootstrap.npm");
    static final String AGENT="0.2.56-dev";
    static void expect(HuSetup run,HuOverview hu,HuSetup.Step expected){
        HuSetup.Step actual=run.next(hu,KIT,"0.1.26-dev",AGENT,true);
        if(actual!=expected)throw new AssertionError(actual+" != "+expected);
    }
    static HuOverview state(String store,String agent,int pid,String manager){
        return new HuOverview(KIT,store,AGENT,agent,false,false,pid,manager,"unknown");
    }
    public static void main(String[] args){
        HuOverview empty=new HuOverview("","unknown","Absent","unknown",false,true);
        HuOverview agent=new HuOverview("","unknown",AGENT,"off",false,true,11,"absent","unknown");
        HuOverview running=state("off","off",11,"running");
        HuOverview mixed=state("off","on",11,"running");
        HuOverview both=state("on","on",11,"running");
        HuSetup core=new HuSetup(true,false);
        expect(core,empty,INSTALL_AGENT);
        expect(core,agent,AGENT_AUTO);
        expect(core,mixed,READY);
        expect(new HuSetup(false,false),agent,READY);
        HuSetup install=new HuSetup(true);
        expect(install,empty,INSTALL_AGENT);
        expect(install,agent,INSTALL_STORE);
        expect(install,running,AGENT_AUTO);
        expect(install,mixed,STORE_AUTO);
        expect(install,both,READY);
        HuSetup unconfirmed=new HuSetup(true);
        expect(unconfirmed,empty,INSTALL_AGENT);
        expect(unconfirmed,state("off","off",0,"inactive"),REVIEW);
        HuSetup partial=new HuSetup(true);
        expect(partial,mixed,STORE_AUTO);
        expect(partial,mixed,REVIEW);
        expect(new HuSetup(true),both,READY);
        expect(new HuSetup(null),mixed,READY);
        expect(new HuSetup(false),both,AGENT_AUTO);
        expect(new HuSetup(false),state("on","off",11,"running"),STORE_AUTO);
        expect(new HuSetup(true),state("unknown","off",11,"running"),REVIEW);
        expect(new HuSetup(true),HuOverview.empty(),REVIEW);
        expect(new HuSetup(true),new HuOverview(KIT,"off","0.2.57-dev","off",false),REVIEW);
        expect(new HuSetup(true),new HuOverview(KIT,"on","0.2.57-dev","on",false,false,10,"running","unknown"),READY);
        String old=StoreBaseline.RELEASE_0125.get("bootstrap.npm");
        StoreOperationState previous=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,"a".repeat(32),old,"host|key");
        if(previous.observedResult(KIT,"running")!=null || previous.observedResult(old,"unknown")!=null
                || previous.observedResult(old,"inactive")!=StoreOperationState.Phase.ALREADY_INSTALLED
                || previous.observedResult(old,"running")!=StoreOperationState.Phase.COMPLETE
                || previous.with(StoreOperationState.Phase.PREPARING).observedResult("","unknown")!=StoreOperationState.Phase.FAILED_BEFORE_EXECUTION)
            throw new AssertionError("Previous installation must be checked against its original digest");
        expect(new HuSetup(true),new HuOverview("a".repeat(64),"off",AGENT,"off",false),REVIEW);
        expect(new HuSetup(true),new HuOverview(KIT,"on","Absent","unknown",false),INSTALL_AGENT);
        expect(new HuSetup(true),new HuOverview(KIT,"on","0.2.55-dev","on",false),INSTALL_AGENT);
        HuSetup start=new HuSetup(null);
        expect(start,state("on","on",0,"inactive"),START_AGENT);
        expect(start,state("on","on",12,"inactive"),START_STORE);
        expect(start,state("on","on",12,"inactive"),REVIEW);
        HuSetup interrupted=new HuSetup(true);
        expect(interrupted,agent,INSTALL_STORE);
        expect(interrupted,state("off","off",11,"inactive"),REVIEW);
        expect(new HuSetup(true),mixed,STORE_AUTO);
        System.out.println("HU setup scenarios passed");
    }
}
