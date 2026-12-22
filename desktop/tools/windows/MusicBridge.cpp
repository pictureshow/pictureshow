/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
#define NOMINMAX
#include <windows.h>
#include <systemmediatransportcontrolsinterop.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <winrt/Windows.Storage.h>
#include <winrt/Windows.Storage.Streams.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <deque>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <utility>

#define API extern "C" __declspec(dllexport)

namespace {
using namespace winrt;
using namespace winrt::Windows::Media;
using winrt::Windows::Foundation::TimeSpan;
using winrt::Windows::Storage::StorageFile;
using winrt::Windows::Storage::Streams::RandomAccessStreamReference;

// MUS-05. The JVM's single music worker owns the apartment, registration and
// display. WinRT handlers only enqueue commands for the shared queue reducer.
struct Apartment {
    Apartment() { init_apartment(apartment_type::multi_threaded); }
    ~Apartment() { uninit_apartment(); }
};

struct Commands {
    std::mutex lock;
    std::deque<std::pair<int, double>> pending;

    void push(int action, double seconds = 0) {
        std::scoped_lock guard(lock);
        pending.emplace_back(action, seconds);
    }

    int poll(double* seconds) {
        std::scoped_lock guard(lock);
        if (pending.empty()) return 0;
        auto [action, value] = pending.front();
        pending.pop_front();
        if (seconds) *seconds = value;
        return action;
    }
};

struct Track {
    std::string title, artist, album, art;
    bool operator==(Track const&) const = default;
};

TimeSpan mediaTime(double seconds) {
    return std::chrono::duration_cast<TimeSpan>(std::chrono::duration<double>(seconds));
}

struct MusicSession {
    Apartment apartment;
    HWND window;
    SystemMediaTransportControls controls{nullptr};
    std::shared_ptr<Commands> commands = std::make_shared<Commands>();
    std::optional<event_token> buttons, seeks;
    Track shown;
    bool published = false;

    explicit MusicSession(HWND owner) : window(owner) {
        auto factory = get_activation_factory<SystemMediaTransportControls, ISystemMediaTransportControlsInterop>();
        check_hresult(factory->GetForWindow(owner, guid_of<SystemMediaTransportControls>(), put_abi(controls)));
    }

    void start() {
        // A late callback after clear can only reach the old session's queue.
        buttons = controls.ButtonPressed([queue = commands](auto const&, auto const& args) {
            using Button = SystemMediaTransportControlsButton;
            switch (args.Button()) {
                case Button::Play: queue->push(1); break;
                case Button::Pause: queue->push(2); break;
                case Button::Previous: queue->push(4); break;
                case Button::Next: queue->push(5); break;
                case Button::Stop: queue->push(7); break;
                default: break;
            }
        });
        seeks = controls.PlaybackPositionChangeRequested([queue = commands](auto const&, auto const& args) {
            queue->push(6, std::chrono::duration<double>(args.RequestedPlaybackPosition()).count());
        });
        controls.IsPlayEnabled(true);
        controls.IsPauseEnabled(true);
        controls.IsStopEnabled(true);
    }

    void show(Track track) {
        if (published && track == shown) return;
        auto display = controls.DisplayUpdater();
        display.ClearAll();
        display.Type(MediaPlaybackType::Music);
        auto music = display.MusicProperties();
        music.Title(to_hstring(track.title));
        music.Artist(to_hstring(track.artist));
        music.AlbumTitle(to_hstring(track.album));
        if (!track.art.empty()) {
            // A private local copy is supplied for this viewer. The system
            // never receives the authenticated server URL.
            try {
                auto path = track.art;
                std::replace(path.begin(), path.end(), '/', '\\');
                auto file = StorageFile::GetFileFromPathAsync(to_hstring(path)).get();
                display.Thumbnail(RandomAccessStreamReference::CreateFromFile(file));
            } catch (hresult_error const&) {
                // A missing or expired image leaves the new track without art.
            }
        }
        display.Update();
        shown = std::move(track);
        published = true;
    }

    void update(double duration, double position, bool playing, bool previous, bool next) {
        if (controls.IsPreviousEnabled() != previous) controls.IsPreviousEnabled(previous);
        if (controls.IsNextEnabled() != next) controls.IsNextEnabled(next);
        auto status = playing ? MediaPlaybackStatus::Playing : MediaPlaybackStatus::Paused;
        if (controls.PlaybackStatus() != status) controls.PlaybackStatus(status);
        SystemMediaTransportControlsTimelineProperties timeline;
        timeline.StartTime(TimeSpan::zero());
        timeline.MinSeekTime(TimeSpan::zero());
        timeline.MaxSeekTime(mediaTime(duration));
        timeline.EndTime(mediaTime(duration));
        timeline.Position(mediaTime(std::clamp(position, 0.0, duration)));
        controls.UpdateTimelineProperties(timeline);
        if (!controls.IsEnabled()) controls.IsEnabled(true);
    }

    ~MusicSession() {
        // Closing the owner window can invalidate individual operations.
        if (buttons) controls.ButtonPressed(*buttons);
        if (seeks) controls.PlaybackPositionChangeRequested(*seeks);
        try { controls.PlaybackStatus(MediaPlaybackStatus::Closed); } catch (...) {}
        try {
            auto display = controls.DisplayUpdater();
            display.ClearAll();
            display.Update();
        } catch (...) {}
        try { controls.IsEnabled(false); } catch (...) {}
    }
};

std::unique_ptr<MusicSession> session;
}

API int ps_music_publish(void* window, const char* title, const char* artist, const char* album,
                         const char* artPath, double durationSeconds, double positionSeconds,
                         int playing, int canPrevious, int canNext) noexcept {
    try {
        auto owner = static_cast<HWND>(window);
        if (!IsWindow(owner) || !title || !artist || !album || !artPath ||
            !std::isfinite(durationSeconds) || !std::isfinite(positionSeconds)) {
            session.reset();
            return 0;
        }
        if (!session || session->window != owner) {
            session.reset();
            session = std::make_unique<MusicSession>(owner);
            session->start();
        }
        session->show({title, artist, album, artPath});
        session->update(std::max(0.0, durationSeconds), positionSeconds, playing != 0, canPrevious != 0, canNext != 0);
        return 1;
    } catch (...) {
        session.reset();
        return 0;
    }
}

API int ps_music_poll(double* seekSeconds) noexcept {
    return session ? session->commands->poll(seekSeconds) : 0;
}

API void ps_music_clear() noexcept {
    session.reset();
}
