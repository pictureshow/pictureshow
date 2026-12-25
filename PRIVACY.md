# Privacy policy

Pictureshow is a Jellyfin client for Android TVs, phones and tablets, published by Legitimate LLC. This policy covers
the Pictureshow app and the pictureshow.app website. It was last changed on 25 December 2026.

## What the app sends, and where

Pictureshow talks to the Jellyfin servers you sign in to. It has no ads, no analytics, no crash reporting and no account
with us, and it sends nothing to Legitimate LLC. The few other places it contacts are listed under "Other places".

When you use it, the app sends your Jellyfin server:

- your user name and password when you sign in (the server answers with an access token, and the password is not kept,
  unless you connect Seerr with it, see below);
- requests for your libraries, artwork, music and video streams, and what you search for;
- what you play and how far you got, what you mark as watched or as a favorite, your playlists and your Home layout, so
  the server can show them on your other devices;
- a description of what your device can play, so the server only transcodes when it has to;
- the app's name and version, your device's name (as set in its settings, or its model if it has none) and a random ID
  for this install, which the server shows in its list of devices.

To find servers on your home network, the app sends a short broadcast that only reaches devices on that network.

If your server's address starts with http:// and not https://, everything between the app and the server travels
unencrypted, your password included.

## Other places

- **Google Play**, each time you open or return to the app, to see whether you have a supporter subscription, and when
  you buy one.
- **Your Seerr server**, if you connect one. It gets your sign-in or API key, your searches and your requests. If you
  connect with your Jellyfin user name and password, the app keeps both, encrypted, to sign in there again. Posters on
  those pages come from TMDB, which sees your IP address and which posters were loaded.
- **Google Cast**, if you cast. Google's Cast software and the device you cast to get the title, its artwork and a link
  to your server with an access token made for that device, which signs it in as you. The app asks the server to cancel
  that token afterwards; if the server can't be reached then, it asks again when you next open the app.
- **YouTube or another site**, if you open a trailer that is there. It opens in that site's app or your browser.

Google's parts of the app, for purchases and for casting, are covered by Google's privacy policy.

## Other devices and apps

- While the app is open, your other devices signed in with the same account can control it through your server: start
  titles, move around in the app and type into its search. In Settings you can turn that off, or allow it to everyone
  your server lets control other devices.
- People you watch together with see your user name.
- If you share a title, the app you choose gets its name and a link to it on your server. If you play a video in another
  player, that player gets the addresses of the video and of the subtitles you chose on your server, the title and your
  place in it. Neither gets your access token, but anyone who has a video's address and can reach your server may be
  able to play it.
- Voice search is done by your device's own speech service, under its privacy policy.
- Android shows the titles of what you download or play in its notifications and media controls.

## Adding another device

A signed-in TV, phone or tablet can let another one in, so you don't have to type an address or a password there. The
two talk directly to each other, only over the Wi-Fi or cable network you're on. A device you let in is signed in as you
and can do everything you can.

- While a device that isn't signed in shows its first page, it announces itself on that network: that a TV, phone or
  tablet is waiting for Pictureshow, its address on the network, and a few random characters.
- When a signed-in Pictureshow finds it and connects, the two tell each other, unencrypted, what kind of device they are
  and their names (the one you gave it in Pictureshow, or its model). A signed-in TV looks for new devices while you
  browse, unless you turn that off in Settings; a phone or tablet does so only while "Add a device" is open.
- Everything after that is encrypted. Once the code was typed or scanned and you let the new device in, it sends the
  name from its own settings, and the signed-in one gives it your server's address and name, your user name and the IDs
  the server uses for both. If you saved an access key for that server, a phone or tablet gives it that too, and a TV
  does if you switch that on. The signed-in device then asks the server to approve the new device's own sign-in. If
  Quick Connect is off on your server, the new device asks for your password instead. Your password and the signed-in
  device's own access token are never handed over.

To scan the code, the app uses the camera of your phone or tablet, after Android has asked you. It looks for the code on
the device itself. No picture is stored or sent.

## What stays on your device

The app keeps the address of each server you add, your user names, the access tokens, your recent searches, its playback
settings (such as streaming quality and subtitle style), your music queue, places your server hasn't taken yet and the
random install ID in its private storage. The access tokens, access keys you add for a server and your Seerr sign-in are
encrypted with a key from your device's own key store. If a device can't do that for the access tokens, they are kept as
they are, protected only by what Android does for every app's storage. Of a PIN the app keeps only a scrambled form. None
of it is included in Android backups or device transfers.

Downloads stay on your device, or on its memory card if you choose that, until you delete them or sign out. The app
doesn't encrypt them.

Signing out ends the session on the device and deletes that account's Seerr sign-in, searches, Home settings, music
queue, unsent places and downloads. Downloads on a memory card that isn't in the device go when the app next starts with
the card in. The app asks your server to cancel the access token and deletes it once that is done. If the server can't
be reached, the app keeps the token, the server's address and its access keys, uses them for nothing else, and asks
again while it runs and each time it starts. When the server hasn't answered for 30 days, the app asks one last time and
then deletes the token anyway.

Your user name, the server's address and your PIN stay, so you can sign in again. Removing the account on the first page
deletes the name and the PIN; removing the server deletes the address and its access keys, once the server has cancelled
the token or those 30 days are over. Cached artwork and your choices of audio and subtitles can stay until you clear the app's data.

Uninstalling deletes everything the app keeps on the device, but not downloads on a memory card that isn't in it. Sign
out first, while your server can be reached, so it cancels the token.

The app writes technical notes about playback to your device's own log, with your server's IDs for titles. It doesn't
send them anywhere.

If your TV's home screen has a Play Next or Watch Next row, the app adds what you're in the middle of to it: the title,
how far you got and a link to its artwork on your server. The access token is never part of that link. The row follows
your server's Continue Watching and Next Up lists, and signing out or switching users clears it. You can turn it off in
Settings. The home screen belongs to your TV's maker, and what it does with the row is covered by their privacy policy.

## Supporter subscriptions

Purchases are processed by Google Play. The app keeps your subscription status and order ID on your device. If you email
a feature request with your supporter code, we use it to check your subscription in Google Play.

## Your server

Your Jellyfin server keeps its own records, such as your watch history and its activity log. Whoever runs the server
controls them, and this policy doesn't cover them.

## Children

The app is not aimed at children and doesn't knowingly collect anything from them. It sends nothing to us automatically.
If you email us a request, you can ask us to delete that email.

## This website

pictureshow.app counts visits with Cloudflare Web Analytics. It sets no cookies and doesn't follow you to other sites.
For each page view, Cloudflare receives the page address, the page that linked to it, your browser and device type, and
how long the page took to load. The app doesn't use it.

If you scan a new device's code with your phone's own camera, you may land on pictureshow.app/join. That page has no
visit counter and no scripts. The code is the part of the address after the #, and browsers don't send that part to a
website.

The site is hosted on GitHub Pages. GitHub logs visitors' IP addresses for security.

## Changes and contact

If the app ever starts sending anything new, this policy will change first, and the change will be listed in the release
notes. Questions: info@legitimateapps.com.
