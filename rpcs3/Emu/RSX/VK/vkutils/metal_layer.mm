#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
#pragma GCC diagnostic ignored "-Wmissing-declarations"
#import <Foundation/Foundation.h>
// Neither AppKit nor NSView exists in the iOS SDK, so iOS takes the UIView layer instead.
#include <TargetConditionals.h>
#import <AppKit/AppKit.h>
#import <QuartzCore/QuartzCore.h>

void* GetCAMetalLayerFromMetalView(void* view)
{
	return ((NSView*)view).layer;
}
#pragma GCC diagnostic pop
