/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 * AppKit window controls and system music controls, independent of JOGL/libmpv.
 */
#import <Cocoa/Cocoa.h>
#import <MediaPlayer/MediaPlayer.h>
#import <objc/runtime.h>
static char desktopChromeObserverKey;
static char desktopChromeActionsKey;
@interface PSChromeActions:NSObject
@property(weak) NSWindow *window;
-(void)close:(id)sender;
@end
@implementation PSChromeActions
-(void)close:(id)sender {
 NSWindow *window=self.window;
 // AWT owns disposal. Its delegate delivers WINDOW_CLOSING and returns NO;
 // Compose can then stop playback/report progress before disposing the window.
 // performClose: on our borderless window does not deliver that delegate call.
 id<NSWindowDelegate> delegate=window.delegate;
 if([delegate respondsToSelector:@selector(windowShouldClose:)]) [delegate windowShouldClose:window];
}
@end
@interface PSChromeObservers:NSObject
@property(strong) id updated;
@property(strong) id closed;
@end
@implementation PSChromeObservers
-(void)dealloc { if(_updated) [NSNotificationCenter.defaultCenter removeObserver:_updated]; if(_closed) [NSNotificationCenter.defaultCenter removeObserver:_closed]; }
@end
@interface PSWindowCall:NSObject
@property(copy) void (^block)(void);
-(void)run;
@end
@implementation PSWindowCall
-(void)run{self.block();}
@end
static void onMain(void(^block)(void)) {
 if(NSThread.isMainThread){block();return;}
 PSWindowCall *c=[PSWindowCall new];c.block=block;
 [c performSelectorOnMainThread:@selector(run) withObject:nil waitUntilDone:YES modes:@[NSRunLoopCommonModes,@"AWTRunLoopMode",NSDefaultRunLoopMode]];
}
const char *ps_window_info(void *ptr) {
 static char *result=NULL;
 if(!ptr) return "{\"error\":\"null window handle\"}";
 onMain(^{
 NSWindow *w=(__bridge NSWindow*)ptr;
 NSMutableArray *buttons=[NSMutableArray array];
 for(NSInteger tag=13700;tag<13703;tag++) {
  NSView *v=[w.contentView viewWithTag:tag];
  if(v) {
   NSPoint point=NSMakePoint(NSMidX(v.frame),NSMidY(v.frame));
   NSView *hit=[w.contentView hitTest:point];
   NSButton *button=(NSButton*)v;
   [buttons addObject:@{@"tag":@(tag),@"frame":NSStringFromRect(v.frame),@"hidden":@(v.hidden),@"superHidden":@(v.superview.hidden),@"hitClass":hit?NSStringFromClass(hit.class):@"nil",@"hitTag":@(hit.tag),@"targetClass":button.target?NSStringFromClass([button.target class]):@"nil",@"action":NSStringFromSelector(button.action)}];
  }
 }
 NSDictionary *d=@{@"customButtons":buttons,@"contentFlipped":@(w.contentView.isFlipped),@"contentBounds":NSStringFromRect(w.contentView.bounds),@"contentFrame":NSStringFromRect(w.contentView.frame),@"class":NSStringFromClass(w.class),@"frame":NSStringFromRect(w.frame),@"screen":NSStringFromRect(w.screen.frame),@"styleMask":@(w.styleMask),@"collectionBehavior":@(w.collectionBehavior),@"level":@(w.level),@"active":@(NSApp.isActive),@"activationPolicy":@(NSApp.activationPolicy),@"nativeFullscreen":@((w.styleMask&NSWindowStyleMaskFullScreen)!=0),@"borderless":@((w.styleMask&NSWindowStyleMaskTitled)==0),@"appDelegate":NSStringFromClass(NSApp.delegate.class),@"mainRunLoopMode":NSRunLoop.currentRunLoop.currentMode?:@"nil",@"maxEDR":@(w.screen.maximumExtendedDynamicRangeColorComponentValue)};
 NSData *data=[NSJSONSerialization dataWithJSONObject:d options:NSJSONWritingPrettyPrinted error:nil];
 free(result);result=calloc(data.length+1,1);memcpy(result,data.bytes,data.length);
 });NSLog(@"ps_window_info return %p",result);return result?result:"{\"error\":\"AppKit callback did not execute\"}";
}
void ps_window_toggle(void *ptr) {
 onMain(^{NSWindow *w=(__bridge NSWindow*)ptr;w.collectionBehavior|=NSWindowCollectionBehaviorFullScreenPrimary;[w toggleFullScreen:nil];});
}

void *ps_window_find(const char *title) {
 __block NSWindow *found=nil;
 onMain(^{for(NSWindow *w in NSApp.windows) if([w.title isEqualToString:[NSString stringWithUTF8String:title]]) {found=w;break;}});
 return (__bridge void*)found;
}

void ps_window_activate(void *ptr) {
 // Probe-only window activation remains cooperative: a background playback or
 // diagnostic call cannot take the keyboard away from the active application.
 onMain(^{if(NSApp.active && ptr) [(__bridge NSWindow*)ptr makeKeyAndOrderFront:nil];});
}

/* AppKit supplies the standard traffic-light buttons on our existing borderless
 * alpha window. Changing its titled style behind AWT changes frame insets and
 * breaks restore geometry, so keep the qualified overlay's window style intact. */
int ps_window_desktop_chrome(void *ptr) {
 if (!ptr) return 0;
 __block int configured=0;
 onMain(^{
  NSWindow *w=(__bridge NSWindow*)ptr;
  w.styleMask |= NSWindowStyleMaskClosable|NSWindowStyleMaskMiniaturizable|NSWindowStyleMaskResizable;
  NSView *content=w.contentView;
  NSArray *kinds=@[@(NSWindowCloseButton), @(NSWindowMiniaturizeButton), @(NSWindowZoomButton)];
  NSArray *actions=@[NSStringFromSelector(@selector(performClose:)), NSStringFromSelector(@selector(miniaturize:)), NSStringFromSelector(@selector(zoom:))];
  PSChromeActions *actionsOwner=objc_getAssociatedObject(w,&desktopChromeActionsKey);
  if(!actionsOwner) {
   actionsOwner=[PSChromeActions new];actionsOwner.window=w;
   objc_setAssociatedObject(w,&desktopChromeActionsKey,actionsOwner,OBJC_ASSOCIATION_RETAIN_NONATOMIC);
  }
  configured=1;
  for (NSUInteger i=0;i<kinds.count;i++) {
   NSInteger tag=13700+i;
   NSButton *button=(NSButton*)[content viewWithTag:tag];
   if(!button) {
    button=[NSWindow standardWindowButton:[kinds[i] unsignedIntegerValue] forStyleMask:NSWindowStyleMaskTitled|NSWindowStyleMaskClosable|NSWindowStyleMaskMiniaturizable|NSWindowStyleMaskResizable];
    button.tag=tag;
    button.target=i==0?actionsOwner:w;
    button.action=i==0?@selector(close:):NSSelectorFromString(actions[i]);
    [content addSubview:button positioned:NSWindowAbove relativeTo:nil];
    button.translatesAutoresizingMaskIntoConstraints=NO;
    [NSLayoutConstraint activateConstraints:@[
     [button.leadingAnchor constraintEqualToAnchor:content.leadingAnchor constant:14+i*20],
     [button.topAnchor constraintEqualToAnchor:content.topAnchor constant:19],
     [button.widthAnchor constraintEqualToConstant:14],
     [button.heightAnchor constraintEqualToConstant:14]
    ]];
   }
   if(!button || button.hidden || button.superview.hidden) configured=0;
  }
  [content layoutSubtreeIfNeeded];
  if(!objc_getAssociatedObject(w,&desktopChromeObserverKey)) {
   PSChromeObservers *observers=[PSChromeObservers new];
   __weak NSWindow *weakWindow=w;
   // Skiko can replace/reorder its native view during resize. Keep standard
   // controls above that view; a stable order performs no mutation per update.
   observers.updated=[NSNotificationCenter.defaultCenter addObserverForName:NSWindowDidUpdateNotification object:w queue:nil usingBlock:^(NSNotification *n) {
    NSView *view=weakWindow.contentView;
    NSView *last=[view viewWithTag:13702];
    if(last && view.subviews.lastObject!=last) {
     for(NSInteger tag=13700;tag<13703;tag++) {
      NSView *button=[view viewWithTag:tag];
      if(button) [view addSubview:button positioned:NSWindowAbove relativeTo:nil];
     }
    }
   }];
   observers.closed=[NSNotificationCenter.defaultCenter addObserverForName:NSWindowWillCloseNotification object:w queue:nil usingBlock:^(NSNotification *n) {
    NSWindow *window=weakWindow;
    if(window) objc_setAssociatedObject(window,&desktopChromeObserverKey,nil,OBJC_ASSOCIATION_RETAIN_NONATOMIC);
   }];
   objc_setAssociatedObject(w,&desktopChromeObserverKey,observers,OBJC_ASSOCIATION_RETAIN_NONATOMIC);
  }
 });
 return configured;
}

/* Over a film the three buttons come and go with the player's own controls. The caller never waits for AppKit. */
void ps_window_chrome_visible(void *ptr,int visible) {
 if(!ptr) return;
 PSWindowCall *c=[PSWindowCall new];
 c.block=^{
  // This runs after the caller went on, and closing the app during a film calls it as the window goes. Only an open
  // window's address is compared; even retaining one that has gone would crash.
  NSWindow *w=nil;
  for(NSWindow *open in NSApp.windows) if((__bridge void*)open==ptr) { w=open; break; }
  if(!w) return;
  for(NSInteger tag=13700;tag<13703;tag++) {
   NSView *button=[w.contentView viewWithTag:tag];
   if(visible) { button.hidden=NO; button.alphaValue=1; }
   else [NSAnimationContext runAnimationGroup:^(NSAnimationContext *context) { context.duration=.26; button.animator.alphaValue=0; }
    completionHandler:^{ if(button.alphaValue==0) button.hidden=YES; }];
  }
 };
 [c performSelectorOnMainThread:@selector(run) withObject:nil waitUntilDone:NO modes:@[NSRunLoopCommonModes,@"AWTRunLoopMode",NSDefaultRunLoopMode]];
}

// MUS-05. The desktop worker owns the session. MediaPlayer callbacks only queue
// commands, so neither the system nor AppKit waits for the player or the JVM.
typedef NS_ENUM(int, PSMusicCommand) {
 PSPlay=1, PSPause, PSToggle, PSPrevious, PSNext, PSSeek, PSStop, PSSkip
};

@interface PSMusicSession : NSObject {
 NSMutableArray<NSArray<NSNumber *> *> *_events;
 NSMutableArray<dispatch_block_t> *_removals;
 NSTimeInterval _lastTime;
 int _lastKey;
}
@property(copy) NSString *artPath;
@property(strong) MPMediaItemArtwork *artwork;
-(void)attach:(MPRemoteCommandCenter *)center;
-(void)detach;
-(int)poll:(double *)seconds;
@end

@implementation PSMusicSession
-(void)bind:(MPRemoteCommand *)command code:(PSMusicCommand)code {
 __weak PSMusicSession *weakSelf=self;
 id token=[command addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *event) {
  PSMusicSession *session=weakSelf;
  if(!session) return MPRemoteCommandHandlerStatusNoActionableNowPlayingItem;
  double seconds=0;
  if(code==PSSeek) seconds=((MPChangePlaybackPositionCommandEvent *)event).positionTime;
  if(code==PSSkip) {
   seconds=((MPSkipIntervalCommandEvent *)event).interval;
   if(event.command==MPRemoteCommandCenter.sharedCommandCenter.skipBackwardCommand) seconds=-seconds;
  }
  @synchronized(session) {
   if(!session->_events) return MPRemoteCommandHandlerStatusNoActionableNowPlayingItem;
   // A play/pause press can arrive as both a toggle and an explicit command.
   // Match the system event time exactly so two quick presses still work.
   int key=code<=PSToggle ? PSToggle : code;
   if(event.timestamp>0 && event.timestamp==session->_lastTime && key==session->_lastKey)
    return MPRemoteCommandHandlerStatusSuccess;
   session->_lastTime=event.timestamp;
   session->_lastKey=key;
   [session->_events addObject:@[@(code),@(seconds)]];
  }
  return MPRemoteCommandHandlerStatusSuccess;
 }];
 [_removals addObject:^{ [command removeTarget:token]; command.enabled=NO; }];
}
-(void)attach:(MPRemoteCommandCenter *)center {
 _events=[NSMutableArray array];
 _removals=[NSMutableArray array];
 [self bind:center.playCommand code:PSPlay];
 [self bind:center.pauseCommand code:PSPause];
 [self bind:center.togglePlayPauseCommand code:PSToggle];
 [self bind:center.previousTrackCommand code:PSPrevious];
 [self bind:center.nextTrackCommand code:PSNext];
 [self bind:center.changePlaybackPositionCommand code:PSSeek];
 [self bind:center.stopCommand code:PSStop];
 [self bind:center.skipForwardCommand code:PSSkip];
 [self bind:center.skipBackwardCommand code:PSSkip];
 center.playCommand.enabled=YES;
 center.pauseCommand.enabled=YES;
 center.togglePlayPauseCommand.enabled=YES;
 center.stopCommand.enabled=YES;
}
-(void)detach {
 @synchronized(self) { _events=nil; }
 for(dispatch_block_t remove in _removals) remove();
 [_removals removeAllObjects];
}
-(int)poll:(double *)seconds {
 @synchronized(self) {
  NSArray<NSNumber *> *event=_events.firstObject;
  if(!event) return 0;
  [_events removeObjectAtIndex:0];
  if(seconds) *seconds=event[1].doubleValue;
  return event[0].intValue;
 }
}
@end

static PSMusicSession *musicSession;

static NSString *musicString(const char *text) {
 return [NSString stringWithUTF8String:text ?: ""] ?: @"";
}

int ps_music_publish(void *window, const char *title, const char *artist, const char *album, const char *artPath,
                     double durationSeconds, double positionSeconds, int playing, int canPrevious, int canNext) {
 @autoreleasepool {
  NSString *path=musicString(artPath);
  BOOL changed=![path isEqualToString:musicSession.artPath];
  NSData *bytes=changed && path.length ? [NSData dataWithContentsOfFile:path] : nil;
  onMain(^{
   MPRemoteCommandCenter *center=MPRemoteCommandCenter.sharedCommandCenter;
   MPNowPlayingInfoCenter *info=MPNowPlayingInfoCenter.defaultCenter;
   if(!center || !info) return;
   if(!musicSession) {
    musicSession=[PSMusicSession new];
    [musicSession attach:center];
   }
   BOOL seekable=durationSeconds>0;
   center.previousTrackCommand.enabled=canPrevious!=0;
   center.nextTrackCommand.enabled=canNext!=0;
   center.changePlaybackPositionCommand.enabled=seekable;
   // Control Center can replace Previous and Next with skip buttons.
   BOOL skip=seekable && !canPrevious && !canNext;
   center.skipForwardCommand.enabled=skip;
   center.skipBackwardCommand.enabled=skip;
   if(changed) {
    musicSession.artPath=path;
    musicSession.artwork=nil;
    NSImage *image=bytes ? [[NSImage alloc] initWithData:bytes] : nil;
    if(image.isValid) {
     musicSession.artwork=[[MPMediaItemArtwork alloc] initWithBoundsSize:image.size
       requestHandler:^NSImage *(CGSize size) { return image; }];
    }
   }
   NSMutableDictionary *card=[@{
    MPMediaItemPropertyTitle:musicString(title),
    MPMediaItemPropertyArtist:musicString(artist),
    MPMediaItemPropertyAlbumTitle:musicString(album),
    MPNowPlayingInfoPropertyMediaType:@(MPNowPlayingInfoMediaTypeAudio),
    MPNowPlayingInfoPropertyElapsedPlaybackTime:@(positionSeconds),
    MPNowPlayingInfoPropertyPlaybackRate:@(playing ? 1.0 : 0.0),
    MPNowPlayingInfoPropertyDefaultPlaybackRate:@1.0
   } mutableCopy];
   if(seekable) card[MPMediaItemPropertyPlaybackDuration]=@(durationSeconds);
   if(musicSession.artwork) card[MPMediaItemPropertyArtwork]=musicSession.artwork;
   info.nowPlayingInfo=card;
   MPNowPlayingPlaybackState state=playing ? MPNowPlayingPlaybackStatePlaying : MPNowPlayingPlaybackStatePaused;
   if(info.playbackState!=state) info.playbackState=state;
  });
  return musicSession!=nil;
 }
}

int ps_music_poll(double *seekSeconds) {
 @autoreleasepool { return [musicSession poll:seekSeconds]; }
}

void ps_music_clear(void) {
 @autoreleasepool {
  if(!musicSession) return;
  onMain(^{
   [musicSession detach];
   musicSession=nil;
   MPNowPlayingInfoCenter *info=MPNowPlayingInfoCenter.defaultCenter;
   info.playbackState=MPNowPlayingPlaybackStateStopped;
   info.nowPlayingInfo=nil;
  });
 }
}
