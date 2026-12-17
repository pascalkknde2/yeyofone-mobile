// Compile the exact shim implementation into an isolated native test executable.
// No test-only command is added to the production ABI.
#include "bridge.cpp"
#include <stdexcept>
#include <iostream>
void require(bool value) { if (!value) throw std::runtime_error("Bridge assertion failed"); }
int main() {
    try {
        require(yv_create(nullptr) == -3);
        require(yv_start(nullptr, 0) == -3);
        YvHandle* handle = nullptr;
        require(yv_create(&handle) == 0);
        YvHandle* duplicate = nullptr;
        require(yv_create(&duplicate) == -5 && duplicate == nullptr);
        require(yv_start(handle, 65536) == -6);
        int result = 0;
        std::thread wrong_thread([&] { result = yv_start(handle, 0); });
        wrong_thread.join();
        require(result == -4);
        require(yv_start(handle, 0) == 0);
        const uint8_t user[] = "fixture", host[] = "localhost";
        YvAccountConfig cfg{1, user, 7, user, 7, host, 9, user, 7, 5060, 0};
        require(yv_account_add_with_media_policy(handle, &cfg, 1) == -6);
        cfg.transport = 1;
        require(yv_account_add_with_media_policy(handle, &cfg, 1) == -6);
        require(yv_account_add_with_media_policy(handle, &cfg, 2) == -6);
        YvAccountNetwork options{"sip:localhost:5090;transport=udp", "sip:localhost:5091;lr", "",
                                 "localhost:3478", "relay-user", "fixture", 723, 0};
        cfg.transport = 0;
        require(yv_account_add_configured(handle, &cfg, 0, &options) == -6); // TURN needs ICE
        options.ice = 1;
        require(yv_account_add_configured(handle, &cfg, 0, &options) == 0);
        auto pool = pjsua_pool_create("account-config", 2048, 2048);
        pjsua_acc_config actual{};
        require(pjsua_acc_get_config(handle->accounts.at(1)->getId(), pool, &actual) == PJ_SUCCESS);
        require(actual.reg_timeout == 723 && pj_strcmp2(&actual.reg_uri, options.registrar) == 0);
        require(actual.proxy_cnt == 1 && pj_strcmp2(&actual.proxy[0], options.proxy) == 0);
        require(actual.ice_cfg.enable_ice && actual.turn_cfg.enable_turn);
        require(pj_strcmp2(&actual.turn_cfg.turn_server, options.turn) == 0); // an explicit port is kept
        require(with_default_turn_port("turn.example.com") == "turn.example.com:3478");
        require(with_default_turn_port("turn.example.com:5349") == "turn.example.com:5349");
        require(with_default_turn_port("203.0.113.9") == "203.0.113.9:3478");
        require(with_default_turn_port("2001:db8::1") == "[2001:db8::1]:3478");
        require(with_default_turn_port("[2001:db8::1]:5349") == "[2001:db8::1]:5349");
        require(actual.media_stun_use == PJSUA_STUN_USE_DISABLED);
        pj_pool_release(pool);
        // A conflicting account must fail before changing the endpoint-wide STUN selection.
        handle->accounts.at(1)->stun_server = "first.example";
        cfg.token = 2;
        options.stun = "different.example";
        require(yv_account_add_configured(handle, &cfg, 0, &options) == -12);
        require(yv_account_remove(handle, 1) == 0);
        // Updating cached devices while idle must not open the microphone or speaker.
        refresh_audio_routes(handle, true);
        require(!handle->endpoint->audDevManager().sndIsActive());
        require(yv_pump(handle) == 0);
        require(!handle->endpoint->audDevManager().sndIsActive());
        YvCallControls controls{};
        require(yv_call_controls(handle,123,&controls)==-6);
        require(yv_call_hold(handle,123,1)==-6);
        require(yv_call_merge(handle,123,124)==-6);
        require(yv_call_merge(handle,123,123)==-6);
        require(yv_call_transfer(handle,123,nullptr,0,0)==-6);
        std::thread control_thread([&]{result=yv_call_hold(handle,123,1);});control_thread.join();require(result==-4);
        std::thread merge_thread([&]{result=yv_call_merge(handle,123,124);});merge_thread.join();require(result==-4);
        YvEvent output{};
        while (yv_next_event(handle, &output) == 1) {}
        // Exercise the real transport callback on another thread, copying only numeric fields.
        std::thread callback_thread([&] {
            pj::OnTransportStateParam event{};
            event.state = PJSIP_TP_STATE_DISCONNECTED;
            event.lastError = 70001;
            for (int i = 0; i < 20; ++i) handle->endpoint->onTransportState(event);
        });
        callback_thread.join();
        unsigned count = 0;
        while (yv_next_event(handle, &output) == 1) {
            require(output.state == PJSIP_TP_STATE_DISCONNECTED && output.error_code == 70001 && output.dropped == 4);
            ++count;
        }
        require(count == 16);
        require(yv_stop(handle) == 0 && yv_stop(handle) == 0);
        require(yv_destroy(handle) == 0);
        std::cout << "Native callback bounds, thread guards and disposal pass\n";
        return 0;
    } catch (...) { return 1; }
}
