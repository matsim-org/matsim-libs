package org.matsim.codeexamples.programming.scenario;

import com.google.inject.Inject;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Scenario;
import org.matsim.contrib.roadpricing.RoadPricingScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes;
import org.matsim.contrib.roadpricing.RoadPricingUtils;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.events.StartupEvent;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;

public class ScenarioElementAndInjection{
	private static final Logger log = LogManager.getLogger( ScenarioElementAndInjection.class ) ;

	@RegisterExtension public MatsimTestUtils utils = new MatsimTestUtils() ;

	/**
	 * This is testing at what phase a scenario element would be available.
	 */
	@Test
	void test1() {
		// not really a test in its current form!

		Config config = ConfigUtils.createConfig() ;
		config.controller().setOutputDirectory( utils.getOutputDirectory() );
		config.controller().setLastIteration( 2 );

		Scenario scenario = ScenarioUtils.loadScenario( config );

		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes( scenario );
		schemes.createAndAddTollScheme( "toll", RoadPricingScheme.TOLL_TYPE_LINK );

		Controler controler = new Controler( scenario ) ;

		controler.addOverridingModule( new AbstractModule(){
			@Override public void install(){
				bind( MyClass.class );
				this.addControlerListenerBinding().toInstance( new StartupListener(){
					@Inject MyClass abc ;
					@Override public void notifyStartup( StartupEvent event ){
						abc.abc();
					}
				} );
			}
		} ) ;

		controler.run() ;

	}

	static class MyClass{
		@Inject MyClass( Scenario scenario ){
			RoadPricingSchemes schemes = (RoadPricingSchemes) scenario.getScenarioElement( RoadPricingSchemes.ELEMENT_NAME );
			Gbl.assertNotNull(schemes);
			String type = schemes.getTollSchemes().get( "toll" ).getType();
			log.warn("roadPricingType="+type);
			Gbl.assertNotNull( type );
		}
		void abc() {
			log.warn("here") ;
		}
	}
}
