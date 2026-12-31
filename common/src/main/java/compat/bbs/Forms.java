package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Bootstrap;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.api.BBSAddonMod;
import mchorse.bbs_mod.api.Subscribe;
import mchorse.bbs_mod.api.events.RegisterFormsEvent;
import mchorse.bbs_mod.api.events.RegisterSourcePacksEvent;
import mchorse.bbs_mod.resources.Link;

public final class Forms implements BBSAddonMod {
    static void connect() {
        BBSMod.events.register(new Forms());
        BBSMod.events.register(new Studio());
    }

    @Subscribe
    public void registerAssets(RegisterSourcePacksEvent event) {
        event.registerAddon(Bootstrap.NAMESPACE, Forms.class);
    }

    @Subscribe
    public void register(RegisterFormsEvent event) {
        event.forms.register(new Link(Bootstrap.NAMESPACE, "model"), ModelForm.Tracked.class);
    }
}
